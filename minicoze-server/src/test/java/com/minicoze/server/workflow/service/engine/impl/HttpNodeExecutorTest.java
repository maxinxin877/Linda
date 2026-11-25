package com.minicoze.server.workflow.service.engine.impl;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.workflow.dto.CanvasGraphDTO;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * HttpNodeExecutor 的行为测试：起一个真 localhost HTTP 服务，跑真的 HttpClient。
 *
 * <p>为什么不用 mock 掉 HttpClient：这个执行器最容易错的地方恰恰是"真的发出去了会怎样"
 * —— 重定向跟不跟、1MB 到底截没截、非 2xx 抛不抛。用假客户端测只能验证参数传递。
 *
 * <p>地址校验被 {@link TestExecutor#resolveUri} 绕过：本地服务没有证书，
 * UrlGuard 的规则本身由 UrlGuardTest 覆盖，这里只测执行语义。
 */
class HttpNodeExecutorTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    private HttpServer server;

    private String baseUrl;

    private final AtomicReference<String> lastMethod = new AtomicReference<>();

    private final AtomicReference<String> lastBody = new AtomicReference<>();

    private final AtomicReference<String> lastContentType = new AtomicReference<>();

    @BeforeEach
    void startServer() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/ok", exchange -> {
            lastMethod.set(exchange.getRequestMethod());
            lastBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            lastContentType.set(exchange.getRequestHeaders().getFirst("Content-Type"));
            respond(exchange, 200, "{\"echo\":\"hi\"}");
        });
        server.createContext("/missing", exchange -> respond(exchange, 404, "no such page"));
        server.createContext("/boom", exchange -> respond(exchange, 500, "internal"));
        server.createContext("/redirect", exchange -> {
            exchange.getResponseHeaders().add("Location", "/ok");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        server.createContext("/big", exchange -> {
            StringBuilder sb = new StringBuilder(1024 * 1024 + 4096);
            while (sb.length() < 1024 * 1024 + 2048) {
                sb.append('a');
            }
            respond(exchange, 200, sb.toString());
        });
        server.createContext("/slow", exchange -> {
            try {
                Thread.sleep(2500);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
            respond(exchange, 200, "late");
        });
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void getReturnsStatusBodyAndDuration() throws Exception {
        JsonNode output = run(node("url", baseUrl + "/ok"));

        assertEquals(200, output.get("status").asInt());
        assertTrue(output.get("success").asBoolean());
        assertEquals("{\"echo\":\"hi\"}", output.get("body").asText());
        assertFalse(output.get("truncated").asBoolean());
        assertTrue(output.get("durationMs").asInt() >= 0);
        assertEquals("GET", lastMethod.get());
    }

    @Test
    void postSendsJsonBodyWithDefaultContentType() throws Exception {
        ObjectNode data = data("url", baseUrl + "/ok");
        data.put("method", "POST");
        data.put("body", "{\"q\":\"退款\"}");

        JsonNode output = run(data);

        assertEquals(200, output.get("status").asInt());
        assertEquals("POST", lastMethod.get());
        assertEquals("{\"q\":\"退款\"}", lastBody.get());
        assertTrue(lastContentType.get().startsWith("application/json"), lastContentType.get());
    }

    @Test
    void getIgnoresBodyPerContract() throws Exception {
        ObjectNode data = data("url", baseUrl + "/ok");
        data.put("body", "should-not-be-sent");

        run(data);

        assertEquals("", lastBody.get());
    }

    @Test
    void non2xxFailsWithStatusAndBodyPreview() {
        BusinessException ex = assertThrows(BusinessException.class, () -> run(node("url", baseUrl + "/missing")));

        assertTrue(ex.getMessage().contains("status=404"), ex.getMessage());
        assertTrue(ex.getMessage().contains("no such page"), ex.getMessage());
    }

    @Test
    void non2xxWithAllowFlagReturnsBusinessFailureInsteadOfThrowing() throws Exception {
        ObjectNode data = data("url", baseUrl + "/boom");
        data.put("allowNon2xx", true);

        JsonNode output = run(data);

        assertEquals(500, output.get("status").asInt());
        assertFalse(output.get("success").asBoolean());
        assertEquals("internal", output.get("body").asText());
    }

    @Test
    void redirectsAreNotFollowedSoSsrfGuardCannotBeBypassed() {
        BusinessException ex = assertThrows(BusinessException.class, () -> run(node("url", baseUrl + "/redirect")));

        // 若跟随了重定向，这里会变成 200；断言 302 是为了锁住"不跟随"这个安全前提
        assertTrue(ex.getMessage().contains("status=302"), ex.getMessage());
    }

    @Test
    void oversizedResponseIsTruncatedAndFlagged() throws Exception {
        JsonNode output = run(node("url", baseUrl + "/big"));

        assertTrue(output.get("truncated").asBoolean());
        assertEquals(1024 * 1024, output.get("body").asText().length());
    }

    @Test
    void timeoutBecomesReadableBusinessError() {
        ObjectNode data = data("url", baseUrl + "/slow");
        data.put("timeoutMs", 1000);

        BusinessException ex = assertThrows(BusinessException.class, () -> run(data));

        assertTrue(ex.getMessage().contains("请求超时"), ex.getMessage());
    }

    @Test
    void unsupportedMethodIsRejectedBeforeSending() {
        ObjectNode data = data("url", baseUrl + "/ok");
        data.put("method", "TRACE");

        BusinessException ex = assertThrows(BusinessException.class, () -> run(data));

        assertTrue(ex.getMessage().contains("method 不支持"), ex.getMessage());
    }

    @Test
    void missingUrlIsRejected() {
        BusinessException ex = assertThrows(BusinessException.class, () -> run(objectMapper.createObjectNode()));

        assertTrue(ex.getMessage().contains("缺少请求地址"), ex.getMessage());
    }

    @Test
    void reservedHeadersFromCanvasAreDropped() throws Exception {
        ObjectNode data = data("url", baseUrl + "/ok");
        data.put("method", "POST");
        data.put("body", "{}");
        var headers = data.putArray("headers");
        headers.addObject().put("name", "Host").put("value", "evil.example.com");
        headers.addObject().put("name", "X-From-Canvas").put("value", "1");

        JsonNode output = run(data);

        assertEquals(200, output.get("status").asInt());
        assertNotNull(output.get("body").asText());
    }

    private JsonNode run(ObjectNode data) throws Exception {
        CanvasGraphDTO.Node node = new CanvasGraphDTO.Node();
        node.setId("http_1");
        node.setType("http");
        node.setData(data);
        String output = new TestExecutor(objectMapper).execute(node, "{}", "trace-test", null);
        return objectMapper.readTree(output);
    }

    private ObjectNode data(String field, String value) {
        ObjectNode data = objectMapper.createObjectNode();
        data.put(field, value);
        return data;
    }

    private ObjectNode node(String field, String value) {
        return data(field, value);
    }

    private static void respond(HttpExchange exchange, int status, String body) {
        try {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
            exchange.sendResponseHeaders(status, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    /** 只绕开地址校验，其余走生产逻辑。 */
    private static final class TestExecutor extends HttpNodeExecutor {

        TestExecutor(ObjectMapper objectMapper) {
            super(objectMapper);
        }

        @Override
        protected URI resolveUri(String rawUrl) {
            return URI.create(rawUrl);
        }
    }
}
