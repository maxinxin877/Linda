package com.minicoze.sdk;

import com.minicoze.sdk.exception.MinicozeException;
import com.minicoze.sdk.model.request.RunRequest;
import com.minicoze.sdk.model.response.RunResponse;
import com.minicoze.sdk.retry.RetryPolicy;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 用 JDK 自带的 HttpServer 起一个假后端，验证三件真正会咬人的事：
 *
 * 1. 401 不重试（重试一万次也还是 401，只会把限流打得更狠）；
 * 2. 5xx 会重试，且最终成功后调用方无感；
 * 3. HTTP 200 但 body.code != 0 必须抛异常 —— 只看状态码会把失败当成功。
 *
 * 这三条以前只能靠人肉跑 SmokeTest，CI 里永远是 0 个用例。
 */
class MinicozeClientHttpTest {

    private HttpServer server;

    private final AtomicInteger hits = new AtomicInteger();

    private final AtomicReference<String> lastTraceHeader = new AtomicReference<>();

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void unauthorizedIsNotRetried() {
        // 401 无论重试多少次都是 401，必须一次就抛
        stub(exchange -> respond(exchange, 401,
                "{\"code\":40101,\"message\":\"API Key 无效或已撤销\",\"traceId\":\"server-trace\"}"));

        MinicozeException ex = assertThrows(MinicozeException.class,
                () -> client(RetryPolicy.of(3, 0)).run("1", RunRequest.of("你好")));

        assertEquals(401, ex.getHttpStatus());
        assertEquals(40101, ex.getCode());
        // 过滤器层的 401 是手写的响应体，不带 traceId；此时必须回退成客户端自己发出去的那个，
        // 否则异常里没有可用链路 id，服务端日志按它一搜就能定位。
        assertNotNull(ex.getTraceId(), "traceId 必须透出，排障全靠它");
        assertEquals(lastTraceHeader.get(), ex.getTraceId(), "异常里的 traceId 应与发出去的请求头一致");
        assertFalse(ex.isRetryable());
        assertEquals(1, hits.get(), "401 只能请求一次");
    }

    @Test
    void serverErrorIsRetriedUntilSuccess() {
        // 前两次 500，第三次成功
        stub(exchange -> {
            int attempt = hits.get();
            if (attempt <= 2) {
                respond(exchange, 500, "{\"code\":50000,\"message\":\"boom\"}");
            } else {
                respond(exchange, 200,
                        "{\"code\":0,\"message\":\"ok\",\"data\":{\"content\":\"你好\",\"requestId\":\"r-1\"}}");
            }
        });

        RunResponse response = client(RetryPolicy.of(3, 0)).run("1", RunRequest.of("你好"));

        assertEquals("你好", response.content());
        assertEquals("r-1", response.requestId());
        assertEquals(3, hits.get(), "前两次失败后应恰好重试到第 3 次");
    }

    @Test
    void businessErrorInHttp200BodyIsThrown() {
        // 项目约定：参数校验失败仍是 HTTP 200 + code=40000，只看状态码会当成成功
        stub(exchange -> respond(exchange, 200,
                "{\"code\":40000,\"message\":\"messages 最多 50 条\",\"traceId\":\"t-2\"}"));

        MinicozeException ex = assertThrows(MinicozeException.class,
                () -> client(RetryPolicy.of(3, 0)).run("1", RunRequest.of("你好")));

        assertEquals(200, ex.getHttpStatus());
        assertEquals(40000, ex.getCode());
        assertFalse(ex.isRetryable(), "业务码错误重试没有意义");
        assertEquals(1, hits.get());
    }

    @Test
    void rateLimitedIsRetriedAndThenThrown() {
        stub(exchange -> respond(exchange, 429, "{\"code\":42900,\"message\":\"日调用量已用尽\"}"));

        MinicozeException ex = assertThrows(MinicozeException.class,
                () -> client(RetryPolicy.of(2, 0)).run("1", RunRequest.of("你好")));

        assertEquals(429, ex.getHttpStatus());
        assertTrue(ex.isRetryable());
        assertEquals(2, hits.get(), "maxAttempts=2 时应尝试两次后放弃");
    }

    @Test
    void customTraceIdIsSentUpstream() {
        stub(exchange -> respond(exchange, 200,
                "{\"code\":0,\"message\":\"ok\",\"data\":{\"content\":\"ok\"}}"));

        String traceId = "0a1b2c3d4e5f60718293a4b5c6d7e8f9";
        client(RetryPolicy.disabled()).run("1", RunRequest.of("你好"), traceId);

        assertEquals(traceId, lastTraceHeader.get(), "调用方指定的 traceId 必须原样透传给服务端");
    }

    @Test
    void illegalTraceIdIsRejectedBeforeSending() {
        stub(exchange -> respond(exchange, 200, "{\"code\":0,\"data\":{}}"));

        assertThrows(IllegalArgumentException.class,
                () -> client(RetryPolicy.disabled()).run("1", RunRequest.of("你好"), "not-a-hex"));

        assertEquals(0, hits.get(), "格式非法的 traceId 不该发出去");
    }

    // ==================== 测试脚手架 ====================

    private MinicozeClient client(RetryPolicy policy) {
        return MinicozeClient.builder()
                .baseUrl("http://127.0.0.1:" + server.getAddress().getPort())
                .apiKey("sk-0123456789abcdef0123456789abcdef")
                .retryPolicy(policy)
                .build();
    }

    private void stub(Handler handler) {
        server.createContext("/", exchange -> {
            hits.incrementAndGet();
            lastTraceHeader.set(exchange.getRequestHeaders().getFirst("X-Trace-Id"));
            try {
                handler.handle(exchange);
            } finally {
                exchange.close();
            }
        });
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.getResponseHeaders().set("X-Trace-Id", "server-trace");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    @FunctionalInterface
    private interface Handler {
        void handle(HttpExchange exchange) throws IOException;
    }
}
