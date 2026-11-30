package com.minicoze.server.openapi.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.openapi.AgentSseFrame;
import com.minicoze.server.openapi.dto.MessageDTO;
import com.minicoze.server.openapi.dto.RunRequestDTO;
import com.minicoze.server.openapi.service.AgentRunService;
import com.minicoze.server.security.TraceIdContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.SynchronousSink;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 真实上游实现：调核心 E 的内部流式接口（HTTP + SSE）。
 *
 * 与 Mock 的区别只在于"帧从哪来"，对外契约完全一致 —— Controller 一行不用改。
 *
 * 三个必须记住的坑：
 * 
 *   E 的载荷在两层 data 里：{@code frame.data.data}
 *   token 字段叫 text，不叫 delta；思维链带 {@code reasoning=true}，必须丢弃
 *   E 超时是静默断连，没有 error 帧 —— 收到 done 才算成功
 * 
 */
@Service
@ConditionalOnProperty(name = "minicoze.core-e.mock", havingValue = "false")
public class HttpAgentRunServiceImpl implements AgentRunService {

    private static final Logger log = LoggerFactory.getLogger(HttpAgentRunServiceImpl.class);

    /**
     * resultPreview 截断长度，与 api_call_log 的快照口径保持一致
     */
    private static final int PREVIEW_MAX = 500;

    private final WebClient webClient;
    private final String serviceToken;
    private final long streamTimeoutMs;
    private final ObjectMapper objectMapper;

    public HttpAgentRunServiceImpl(@Value("${minicoze.core-e.base-url}") String baseUrl,
                                   @Value("${minicoze.internal.token}") String serviceToken,
                                   @Value("${minicoze.core-e.stream-timeout-ms:310000}") long streamTimeoutMs,
                                   ObjectMapper objectMapper) {
        this.webClient = WebClient.builder().baseUrl(baseUrl).build();
        this.serviceToken = serviceToken;
        this.streamTimeoutMs = streamTimeoutMs;
        this.objectMapper = objectMapper;
    }

    @Override
    public Flux<AgentSseFrame> stream(Long userId, String agentId, RunRequestDTO request) {
        return stream(userId, agentId, request, null);
    }

    @Override
    public Flux<AgentSseFrame> stream(Long userId, String agentId, RunRequestDTO request,
                                      Long publishedVersionId) {
        // 上游 traceId：每次新生成，绝不复用对外那个
        String upstreamTraceId = TraceIdContext.newTraceId();
        AtomicBoolean sawDone = new AtomicBoolean(false);
        AtomicInteger refIndex = new AtomicInteger();

        Flux<ServerSentEvent<String>> events = webClient.post()
                .uri("/api/internal/agent/sdk-stream")
                .header("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                .header("Accept", MediaType.TEXT_EVENT_STREAM_VALUE)
                .header("X-Service-Token", serviceToken)
                .header("X-User-Id", String.valueOf(userId))
                .header("X-Trace-Id", upstreamTraceId)
                .bodyValue(buildBody(agentId, request, publishedVersionId))
                .retrieve()
                // Spring 自带 SSE 解码，能把 "event:start" 和 "data:{...}" 拆好
                //必须指定泛型<String>:裸ServerSentEvent.class 会把data反序列为linkedhashmap
                .bodyToFlux(new ParameterizedTypeReference<ServerSentEvent<String>>() {
                });

        return toFrames(events, refIndex)
                .doOnNext(f -> {
                    if ("done".equals(f.event())) {
                        sawDone.set(true);
                    }
                })
                .timeout(Duration.ofMillis(streamTimeoutMs))
                // E 超时是静默断连：没有 done 就补一个 error 帧
                .concatWith(Flux.defer(() -> sawDone.get()
                        ? Flux.empty()
                        : Flux.just(errorFrame(ErrorCode.AGENT_TIMEOUT.getCode(),
                        "上游连接已关闭但未收到 done 帧", upstreamTraceId))))
                .onErrorResume(e -> mapError(e, upstreamTraceId));
    }

    /**
     * 上游帧到对外帧的转换管道。
     *
     * 单独抽成方法是为了能在单测里用 Flux.just 直接喂帧，不必起一个 WebClient。
     *
     * 必须用 handle 而不是 map：toFrame 用 null 表示「丢弃这一帧」（空帧、脏帧、
     * 思维链、未知类型），而 Reactor 的 map 不允许返回 null，会抛
     * "The mapper returned a null value" 并终止整条流。filter 写在 map 之后是死代码，
     * 因为 map 先抛异常，后面的算子根本执行不到。
     */
    Flux<AgentSseFrame> toFrames(Flux<ServerSentEvent<String>> events, AtomicInteger refIndex) {
        return events.<AgentSseFrame>handle(
                (ServerSentEvent<String> evt, SynchronousSink<AgentSseFrame> sink) -> {
                    AgentSseFrame frame = toFrame(evt.event(), evt.data(), refIndex);
                    if (frame != null) {
                        sink.next(frame);
                    }
                });
    }

    /**
     * 组装请求体：只有 agentId + messages，E 不接收 isPreview / stream
     */
    private String buildBody(String agentId, RunRequestDTO request, Long publishedVersionId) {
        ObjectNode body = objectMapper.createObjectNode();
        body.put("agentId", Long.parseLong(agentId));
        if (publishedVersionId != null) body.put("publishedVersionId", publishedVersionId);
        ArrayNode messages = body.putArray("messages");
        for (MessageDTO m : request.messages()) {
            messages.addObject().put("role", m.role()).put("content", m.content());
        }
        return body.toString();
    }

    /**
     * E 的一帧 → D 对外的一帧。
     *
     * @return null 表示丢弃（思维链、未知类型）
     */
    private AgentSseFrame toFrame(String event, String data, AtomicInteger refIndex) {
        if (data == null || data.isEmpty()) {
            return null;
        }
        JsonNode root;
        try {
            root = objectMapper.readTree(data);
        } catch (Exception e) {
            log.warn("[core-e] 帧解析失败，已跳过。event={}, msg={}", event, e.getMessage());
            return null;
        }

        // error 帧的 code 在信封顶层
        int code = root.path("code").asInt(0);
        if (code != 0) {
            return errorFrame(code, root.path("message").asText("上游返回错误"), null);
        }

        // 两层 data：外层 {code,message,data}，内层 {type,data}
        JsonNode payload = root.path("data");
        String type = payload.path("type").asText(event);
        JsonNode d = payload.path("data");

        switch (type) {
            case "start":
                return frame("start", obj()
                        .put("traceId", d.path("traceId").asText(null))
                        .putNull("messageId")            // E 不落 message 表，恒 null
                        .put("seq", 1));

            case "token":
                // 思维链不能拼进正文
                if (d.path("reasoning").asBoolean(false)) {
                    return null;
                }
                return frame("token", obj().put("delta", d.path("text").asText("")));

            case "tool_call":
                return frame("tool_call", obj()
                        .put("toolCallId", d.path("toolCallId").asText(null))
                        .put("toolName", d.path("toolName").asText(null)));

            case "tool_result":
                return frame("tool_result", obj()
                        .put("toolCallId", d.path("toolCallId").asText(null))
                        .put("status", d.path("status").asText(null))
                        .put("resultPreview", preview(d.path("output")))
                        .put("durationMs", d.path("durationMs").asInt(0)));

            case "reference":
                return frame("reference", obj()
                        .put("index", refIndex.getAndIncrement())
                        .put("docName", d.path("documentName").asText(null))   // 字段名不同
                        .put("chunkId", d.path("chunkId").asText(null))
                        .put("score", d.path("score").asDouble(0))
                        .putNull("snippet"));                                  // E 不提供摘要

            case "done":
                return frame("done", obj()
                        .putNull("messageId")
                        .put("promptTokens", d.path("promptTokens").asInt(0))
                        .put("completionTokens", d.path("completionTokens").asInt(0))
                        .put("totalTokens", d.path("totalTokens").asInt(0))
                        .put("ttftMs", d.path("ttftMs").asInt(0))
                        .put("durationMs", d.path("durationMs").asInt(0)));

            default:
                return null;
        }
    }

    /**
     * 工具返回值结构不定 → 统一序列化成字符串并截断
     */
    private String preview(JsonNode output) {
        if (output == null || output.isNull() || output.isMissingNode()) {
            return null;
        }
        String text = output.isTextual() ? output.asText() : output.toString();
        return text.length() <= PREVIEW_MAX ? text : text.substring(0, PREVIEW_MAX);
    }

    /**
     * 上游失败统一降级成 error 帧：此时响应头已提交，改不了 HTTP 状态码
     */
    private Flux<AgentSseFrame> mapError(Throwable e, String traceId) {
        int code = ErrorCode.UPSTREAM_ERROR.getCode();
        String message = "上游执行失败：" + e.getMessage();

        if (e instanceof WebClientResponseException wre) {
            // 请求阶段失败：body 是 Result JSON（不是 SSE）
            try {
                JsonNode n = objectMapper.readTree(wre.getResponseBodyAsString());
                if (n.hasNonNull("code")) {
                    code = n.path("code").asInt(code);
                }
                if (n.hasNonNull("message")) {
                    message = n.path("message").asText(message);
                }
            } catch (Exception ignore) {
                // body 不是 JSON，保留默认
            }
        }
        log.warn("[core-e] 调用失败 code={} msg={}", code, message);
        return Flux.just(errorFrame(code, message, traceId));
    }

    private AgentSseFrame frame(String event, ObjectNode body) {
        return new AgentSseFrame(event, body.toString());
    }

    private AgentSseFrame errorFrame(int code, String message, String traceId) {
        ObjectNode body = obj();
        body.put("code", code);
        body.put("message", message == null ? "" : message);
        if (traceId != null) {
            body.put("traceId", traceId);
        }
        return frame("error", body);
    }

    private ObjectNode obj() {
        return objectMapper.createObjectNode();
    }
}
