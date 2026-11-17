package com.minicoze.sdk;

import com.fasterxml.jackson.databind.JsonNode;
import com.minicoze.sdk.exception.MinicozeException;
import com.minicoze.sdk.handler.StreamHandler;
import com.minicoze.sdk.model.event.StreamEvent;
import com.minicoze.sdk.model.request.RunRequest;
import com.minicoze.sdk.model.response.RunResponse;
import com.minicoze.sdk.retry.RetryPolicy;
import com.minicoze.sdk.util.Json;
import com.minicoze.sdk.util.SseReader;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * MiniCoze Agent SDK 入口。
 *
 * <pre>{@code
 * MinicozeClient client = MinicozeClient.builder()
 *         .baseUrl("http://localhost:8080/api")
 *         .apiKey("sk-xxxx")
 *         .build();
 *
 * RunResponse resp = client.run("123", RunRequest.of("你好"));
 * }</pre>
 *
 * <p>⚠️ 本类线程安全（无状态，HttpClient 本身线程安全），可以全局复用一个实例。
 */
public final class MinicozeClient {

    private static final String DEFAULT_BASE_URL = "http://localhost:8080/api";
    private static final String TRACE_HEADER = "X-Trace-Id";
    private static final Pattern TRACE_ID_PATTERN = Pattern.compile("^[0-9a-f]{32}$");
    ;

    private final String baseUrl;
    private final String apiKey;
    private final HttpClient httpClient;
    private final RetryPolicy retryPolicy;
    private final Duration runTimeout;

    private MinicozeClient(Builder b) {
        this.baseUrl = b.baseUrl.endsWith("/")
                ? b.baseUrl.substring(0, b.baseUrl.length() - 1)
                : b.baseUrl;
        this.apiKey = b.apiKey;
        this.retryPolicy = b.retryPolicy;
        this.runTimeout = b.runTimeout;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(b.connectTimeout)
                // ⑤ 统一走 HTTP/1.1：SSE 在 1.1 下行为最可预期
                .version(HttpClient.Version.HTTP_1_1)
                .build();
    }

    public static Builder builder() {
        return new Builder();
    }

    // ==================== 同步 ====================

    /**
     * 同步调用（推荐写法）：智能体由 API Key 的绑定关系决定，不用传 agentId。
     *
     * <p>地址是 {@code POST /v1/agents/run}。调用方不必知道智能体 ID，
     * 换智能体只需换一把 Key。
     *
     * @throws MinicozeException 任何失败（网络 / 非 2xx / 业务 code != 0）
     */
    public RunResponse run(RunRequest request) {
        return run(request, null);
    }

    /**
     * 带自定义 traceId 的同步调用（智能体由 API Key 绑定决定）。
     *
     * @param traceId 32 位小写十六进制，或 null
     */
    public RunResponse run(RunRequest request, String traceId) {
        traceId = resolveTraceId(traceId);
        HttpRequest httpRequest = newRequest(null, "run", request, traceId)
                .header("Accept", "application/json")
                .timeout(runTimeout)
                .build();

        return sendRun(httpRequest, traceId);
    }

    /**
     * 同步调用，等服务端把整条流聚合成 JSON 后一次返回。
     *
     * <p>这是带 agentId 的旧写法，仍可用；新接入建议用 {@link #run(RunRequest)}。
     *
     * @throws MinicozeException 任何失败（网络 / 非 2xx / 业务 code != 0）
     */
    public RunResponse run(String agentId, RunRequest request) {
        return run(agentId, request, null);
    }

    /**
     * 带自定义 traceId 的同步调用。
     *
     * <p>传同一个 traceId 便于全链路排查；传 null 则自动生成。
     *
     * @param traceId 32 位小写十六进制，或 null
     */
    public RunResponse run(String agentId, RunRequest request, String traceId) {
        traceId = resolveTraceId(traceId);
        HttpRequest httpRequest = newRequest(agentId, "run", request, traceId)
                .header("Accept", "application/json")
                .timeout(runTimeout)          // ① /run 可以设超时
                .build();

        return sendRun(httpRequest, traceId);
    }

    /**
     * 同步请求的重试与响应解析。
     *
     * <p>带 agentId 与不带 agentId 的两个入口共用，避免两份重试逻辑走偏。
     */
    private RunResponse sendRun(HttpRequest httpRequest, String traceId) {
        int attempt = 0;
        while (true) {
            attempt++;
            try {
                HttpResponse<String> resp = httpClient.send(httpRequest,
                        HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));

                if (resp.statusCode() == 200) {
                    return parseRunResponse(resp, traceId);
                }

                MinicozeException ex = errorOf(resp.statusCode(), resp.body(), traceId);
                if (!canRetry(attempt, ex.isRetryable())) {
                    throw ex;
                }
                pause(retryPolicy.delayMsBeforeAttempt(attempt + 1));

            } catch (IOException e) {
                // 连接失败、超时、对端重置：可重试
                MinicozeException ex = new MinicozeException(
                        "网络异常：" + e.getMessage(), 0, -1, traceId, e);
                if (!canRetry(attempt, true)) {
                    throw ex;
                }
                pause(retryPolicy.delayMsBeforeAttempt(attempt + 1));

            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new MinicozeException("调用被中断", 0, -1, traceId, e);
            }
        }
    }


    // ==================== 流式 ====================

    /**
     * 流式调用，逐帧回调，阻塞当前线程直到 {@code done} 或流结束。
     *
     * <p>⚠️ 回调在调用线程上同步执行，别在里面做耗时操作。
     */
    public void stream(String agentId, RunRequest request, StreamHandler handler) {
        stream(agentId, request, handler, null);
    }

    /**
     * 带自定义 traceId 的流式调用，语义同 {@link #run(String, RunRequest, String)}
     */
    public void stream(String agentId, RunRequest request, StreamHandler handler, String traceId) {
        Objects.requireNonNull(handler, "handler 不能为空");
        traceId = resolveTraceId(traceId);

        HttpRequest httpRequest = newRequest(agentId, "stream", request, traceId)
                .header("Accept", "text/event-stream")
                // ① 这里刻意不设 timeout：设了会把长流掐断
                .build();

        sendStream(httpRequest, handler, traceId);
    }

    /**
     * 流式调用（推荐写法）：智能体由 API Key 的绑定关系决定，不用传 agentId。
     *
     * <p>地址是 {@code POST /v1/agents/stream}。
     */
    public void stream(RunRequest request, StreamHandler handler) {
        stream(request, handler, null);
    }

    /**
     * 带自定义 traceId 的流式调用（智能体由 API Key 绑定决定）。
     */
    public void stream(RunRequest request, StreamHandler handler, String traceId) {
        Objects.requireNonNull(handler, "handler 不能为空");
        traceId = resolveTraceId(traceId);

        HttpRequest httpRequest = newRequest(null, "stream", request, traceId)
                .header("Accept", "text/event-stream")
                .build();

        sendStream(httpRequest, handler, traceId);
    }

    /**
     * 流式请求的重试与帧分发。
     *
     * <p>带 agentId 与不带 agentId 的两个入口共用。
     */
    private void sendStream(HttpRequest httpRequest, StreamHandler handler, String traceId) {
        int attempt = 0;
        while (true) {
            attempt++;
            boolean receivedAnyFrame = false;
            try {
                HttpResponse<InputStream> resp = httpClient.send(httpRequest,
                        HttpResponse.BodyHandlers.ofInputStream());

                // ④ 非 2xx 时 body 是 JSON（如 429 的限流响应），不能当 SSE 读
                if (resp.statusCode() != 200) {
                    MinicozeException ex = errorOf(resp.statusCode(), readAll(resp.body()), traceId);
                    if (!canRetry(attempt, ex.isRetryable())) {
                        throw ex;
                    }
                    pause(retryPolicy.delayMsBeforeAttempt(attempt + 1));
                    continue;
                }

                boolean sawDone = false;
                try (SseReader reader = new SseReader(resp.body())) {
                    StreamEvent event;
                    while ((event = reader.next()) != null) {
                        receivedAnyFrame = true;
                        if (dispatch(event, handler, traceId)) {
                            sawDone = true;     // 只有 done 帧算正常收尾
                            break;
                        }
                    }
                }
                if (!sawDone) {
                    // 🔴 流被关闭但没收到 done：核心 E 300s 静默断连就是这个形态（E 文档 §8.1）
                    //    一帧都没收到 = 连接刚建就断，可重试；
                    //    已经吐过帧就不能重试了，重试会让用户看到重复内容
                    if (!receivedAnyFrame && canRetry(attempt, true)) {
                        pause(retryPolicy.delayMsBeforeAttempt(attempt + 1));
                        continue;
                    }
                    throw new MinicozeException(
                            "连接已关闭但未收到 done 帧", 200, -1, traceId, null);
                }
                return;

            } catch (IOException e) {
                // ③ 已经吐出过帧，绝不重试 —— 否则用户会看到重复内容
                if (receivedAnyFrame || !canRetry(attempt, true)) {
                    throw new MinicozeException("流式读取失败：" + e.getMessage(), 0, -1, traceId, e);
                }
                pause(retryPolicy.delayMsBeforeAttempt(attempt + 1));

            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new MinicozeException("调用被中断", 0, -1, traceId, e);
            }
        }
    }

    // ==================== 内部 ====================

    private HttpRequest.Builder newRequest(String agentId, String action, RunRequest request, String traceId) {
        // agentId 为空时用不带 ID 的地址：智能体由 API Key 的绑定关系决定
        String uri = agentId == null || agentId.isBlank()
                ? baseUrl + "/v1/agents/" + action
                : baseUrl + "/v1/agents/" + agentId + "/" + action;
        String body;
        try {
            body = Json.MAPPER.writeValueAsString(request);
        } catch (Exception e) {
            throw new MinicozeException("请求序列化失败", 0, -1, traceId, e);
        }
        return HttpRequest.newBuilder(URI.create(uri))
                .header("Authorization", "Bearer " + apiKey)
                .header("Content-Type", "application/json")
                // ② 客户端自带 traceId：网络层就失败时也有据可查
                .header(TRACE_HEADER, traceId)
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
    }

    private RunResponse parseRunResponse(HttpResponse<String> resp, String traceId) {
        JsonNode root;
        try {
            root = Json.MAPPER.readTree(resp.body());
        } catch (Exception e) {
            throw new MinicozeException("响应不是合法 JSON", resp.statusCode(), -1, traceId, e);
        }
        if (root == null) {
            throw new MinicozeException("响应为空", resp.statusCode(), -1, traceId, null);
        }

        int code = root.path("code").asInt(0);
        if (code != 0) {
            // HTTP 200 但业务失败（如 40002 邮箱或密码错误）
            throw new MinicozeException(
                    root.path("message").asText("业务处理失败"),
                    resp.statusCode(), code,
                    traceIdOf(resp, root, traceId), null);
        }

        JsonNode data = root.path("data");
        if (data.isMissingNode() || data.isNull()) {
            return null;
        }
        try {
            return Json.MAPPER.treeToValue(data, RunResponse.class);
        } catch (Exception e) {
            throw new MinicozeException("响应解析失败：" + e.getMessage(),
                    resp.statusCode(), code, traceId, e);
        }
    }

    /**
     * 分发一帧。
     *
     * @return true 表示收到 done，流正常结束
     * @throws MinicozeException error 帧 —— 上游用 error 替代 done，必须当失败抛出
     */
    private boolean dispatch(StreamEvent event, StreamHandler handler, String traceId) {
        String type = event.type();
        if (type == null) {
            return false;
        }
        switch (type) {
            case "start" -> handler.onStart(event.data());
            case "token" -> handler.onDelta(event.data());
            case "tool_call" -> handler.onToolCall(event.data());
            case "tool_result" -> handler.onToolResult(event.data());
            case "reference" -> handler.onReference(event.data());
            case "done" -> {
                handler.onDone(event.data());
                return true;
            }
            case "error" -> {
                // 先回调（让调用方留现场），再抛 —— 只回调不抛的话，
                // 没实现 onError 的使用者完全感知不到失败，stream() 会静默返回
                handler.onError(event.data());
                JsonNode d = event.data();
                int code = d == null ? -1 : d.path("code").asInt(-1);
                String msg = d == null ? "上游返回错误" : d.path("message").asText("上游返回错误");
                throw new MinicozeException(msg, 200, code, traceId, null);
            }
            default -> {
                // 未知帧类型：向后兼容，忽略
            }
        }
        return false;
    }

    private MinicozeException errorOf(int status, String body, String traceId) {
        int code = status;
        String message = "HTTP " + status;
        String tid = traceId;
        try {
            JsonNode root = Json.MAPPER.readTree(body);
            if (root != null) {
                if (root.hasNonNull("code")) {
                    code = root.path("code").asInt(code);
                }
                if (root.hasNonNull("message")) {
                    message = root.path("message").asText(message);
                }
                if (tid == null && root.hasNonNull("traceId")) {
                    tid = root.path("traceId").asText(null);
                }
            }
        } catch (Exception ignore) {
            // body 不是 JSON：保留默认 message
        }
        return new MinicozeException(message, status, code, tid, null);
    }

    private String traceIdOf(HttpResponse<?> resp, JsonNode body, String fallback) {
        return resp.headers().firstValue(TRACE_HEADER)
                .orElseGet(() -> body.path("traceId").asText(fallback));
    }

    private boolean canRetry(int attempt, boolean retryable) {
        return retryable && retryPolicy.enabled() && attempt < retryPolicy.maxAttempts();
    }

    private static void pause(long ms) {
        if (ms <= 0) {
            return;
        }
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new MinicozeException("重试等待被中断", 0, -1, null, e);
        }
    }

    private static String readAll(InputStream in) {
        try {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return "";
        }
    }

    private static String newTraceId() {
        // UUID 去掉横线就是 32 位小写 hex，正好满足服务端 ^[0-9a-f]{32}$
        return UUID.randomUUID().toString().replace("-", "");
    }

    private static String resolveTraceId(String traceId) {
        if (traceId == null || traceId.isBlank()) {
            return newTraceId();
        }
        String t = traceId.trim();
        if (!TRACE_ID_PATTERN.matcher(t).matches()) {
            throw new IllegalArgumentException(
                    "traceId 必须是 32 位小写十六进制，如 0a1b2c3d4e5f60718293a4b5c6d7e8f9");
        }
        return t;
    }

    // ==================== Builder ====================

    public static final class Builder {
        private String baseUrl = DEFAULT_BASE_URL;
        private String apiKey;
        private Duration connectTimeout = Duration.ofSeconds(10);
        private Duration runTimeout = Duration.ofSeconds(65);
        private RetryPolicy retryPolicy = RetryPolicy.defaults();

        private Builder() {
        }

        /**
         * 服务端地址，含 context-path，如 http://localhost:8080/api
         */
        public Builder baseUrl(String value) {
            this.baseUrl = Objects.requireNonNull(value, "baseUrl 不能为空");
            return this;
        }

        public Builder apiKey(String value) {
            this.apiKey = value;
            return this;
        }

        /**
         * 连接建立超时，默认 10s
         */
        public Builder connectTimeout(Duration value) {
            this.connectTimeout = value;
            return this;
        }

        /**
         * /run 的整体超时，默认 65s（比服务端 60s 略大，让服务端的超时先触发）
         */
        public Builder runTimeout(Duration value) {
            this.runTimeout = value;
            return this;
        }

        public Builder retryPolicy(RetryPolicy value) {
            this.retryPolicy = value;
            return this;
        }

        public MinicozeClient build() {
            if (apiKey == null || apiKey.isBlank()) {
                throw new IllegalArgumentException("apiKey 不能为空");
            }

            // ① 去掉粘贴时可能带上的空格 / 换行（从网页复制 Key 经常带）
            this.apiKey = apiKey.trim();

            // ② HTTP 头只允许可见 ASCII（0x21-0x7E），中文 / 全角 / 换行会让 HttpClient
            //    抛一句无法定位的 "invalid header value"，这里提前拦住并说明原因
            if (!this.apiKey.matches("[\\x21-\\x7E]+")) {
                throw new IllegalArgumentException(
                        "apiKey 含非法字符（HTTP 头只允许可见 ASCII）：请检查是否带中文、空格或换行");
            }

            // ③ baseUrl 兜底：写错协议会在 URI.create 抛非法字符异常，同样难定位
            this.baseUrl = baseUrl.trim();
            if (!baseUrl.startsWith("http://") && !baseUrl.startsWith("https://")) {
                throw new IllegalArgumentException("baseUrl 必须以 http:// 或 https:// 开头");
            }

            return new MinicozeClient(this);
        }

    }
}
