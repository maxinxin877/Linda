package com.minicoze.server.openapi.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.minicoze.server.openapi.AgentSseFrame;
import com.minicoze.server.openapi.dto.MessageDTO;
import com.minicoze.server.openapi.dto.RunRequestDTO;
import com.minicoze.server.openapi.service.AgentRunService;
import com.minicoze.server.security.TraceIdContext;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * 假后厨：本地按核心 E 的帧格式吐 7 帧，不依赖任何上游。
 *
 * <p>帧顺序严格照抄接口文档 §2.2 —— start → token×N → tool_call → tool_result
 * → reference → done。将来切真实实现时，Controller 一行都不用改。
 *
 * <p>⚠️ <b>默认不延迟</b>（mock-delay-ms=0）：延迟要走 delayElements，那会切到
 * reactor 的 parallel 线程，ThreadLocal（traceId / API Key 身份）不跨线程传递，
 * 排查时会看到「日志没有 traceId」。要演示流式效果时把配置调成 30~80 即可。
 *
 * <p>⚠️ start / done 帧的 traceId 用的是<b>新生成的上游 traceId</b>，
 * 不是对外的那个 —— 与真实实现的语义保持一致（真实链路复用会撞核心 E 的 40901）。
 */

@Service
@ConditionalOnProperty(name = "minicoze.core-e.mock", havingValue = "true", matchIfMissing = true)
public class MockAgentRunServiceImpl implements AgentRunService {
    //start帧的标记状态
    private static final String STATUS_STREAMING = "STREAMING";

    //json序列化，用来构造每一帧的json序列字符串
    private final ObjectMapper objectMapper;

    //单帧间隔延迟，设置minicoze.core-e.mock-delay-ms:0，默认0，一次性吐出；设置成30-80ms模拟打字流式效果
    private final long delayMs;

    public MockAgentRunServiceImpl(ObjectMapper objectMapper,
                                   @org.springframework.beans.factory.annotation.Value(
                                           "${minicoze.core-e.mock-delay-ms:0}") long delayMs) {
        this.objectMapper = objectMapper;
        this.delayMs = delayMs;
    }

    /**
     * 逻辑：buildFrames（）一次性在当前线程把全部帧对象提前构造好，
     * `Flux.fromIterable(frames)`：把 List 包装成 Reactor Flux（0~N 个元素流，适配 WebFlux SSE 返回）
     * 最后判断延迟返回
     */
    @Override
    public Flux<AgentSseFrame> stream(Long userId, String agentId, RunRequestDTO request) {
        List<AgentSseFrame> frames = buildFrames(agentId, request);
        Flux<AgentSseFrame> flux = Flux.fromIterable(frames);
        return delayMs > 0 ? flux.delayElements(Duration.ofMillis(delayMs)) : flux;
    }

    private List<AgentSseFrame> buildFrames(String agentId, RunRequestDTO request) {
        // 上游 traceId：每次调用新生成，绝不复用对外的那个
        String upstreamTraceId = TraceIdContext.newTraceId();
        String messageId = String.valueOf(System.currentTimeMillis()) + "000";

        List<AgentSseFrame> frames = new ArrayList<>();

        // ① start:会话开始帧
        ObjectNode start = objectMapper.createObjectNode();
        start.put("traceId", upstreamTraceId);
        start.put("messageId", messageId);
        start.put("seq", 2);
        start.put("status", STATUS_STREAMING);
        frames.add(new AgentSseFrame("start", start.toString()));

        // ② token × N（逐字推送，与真实链路一致）
        String answer = "这是来自 Mock 的回复。你刚才问的是："
                + lastUserContent(request.messages())
                + "。核心 E 接口就绪后，这里会换成真实的流式输出。";
        for (char c : answer.toCharArray()) {
            ObjectNode token = objectMapper.createObjectNode();
            token.put("delta", String.valueOf(c));
            frames.add(new AgentSseFrame("token", token.toString()));
        }

        // ③ tool_call：agent决定调用工具
        String toolCallId = String.valueOf(System.currentTimeMillis()) + "001";
        ObjectNode toolCall = objectMapper.createObjectNode();
        toolCall.put("toolCallId", toolCallId);
        toolCall.put("toolName", "search__webSearch");
        toolCall.put("toolSource", "PLUGIN");
        toolCall.put("stepNo", 1);
        frames.add(new AgentSseFrame("tool_call", toolCall.toString()));

        // ④ tool_result：工具执行结果
        ObjectNode toolResult = objectMapper.createObjectNode();
        toolResult.put("toolCallId", toolCallId);
        toolResult.put("status", "SUCCEEDED");
        toolResult.put("durationMs", 820);
        toolResult.put("resultPreview", "共 5 条结果（Mock）");
        frames.add(new AgentSseFrame("tool_result", toolResult.toString()));

        // ⑤ reference：引用文档片段
        ObjectNode reference = objectMapper.createObjectNode();
        reference.put("index", 1);
        reference.put("docName", "产品手册.pdf");
        reference.put("chunkId", "78123");
        reference.put("score", 0.87);
        reference.put("snippet", "这是 Mock 的引用片段……");
        frames.add(new AgentSseFrame("reference", reference.toString()));

        // ⑥ done：整条流结束帧
        ObjectNode done = objectMapper.createObjectNode();
        done.put("traceId", upstreamTraceId);
        done.put("messageId", messageId);
        done.put("promptTokens", 1520);
        done.put("completionTokens", answer.length());
        done.put("totalTokens", 1520 + answer.length());
        done.put("ttftMs", 620);
        done.put("durationMs", 2340);
        frames.add(new AgentSseFrame("done", done.toString()));

        return frames;
    }

    //从消息列表倒序找最后一条role=user的消息内容，拿到用户最新提问，塞进mock的回复文本
    private String lastUserContent(List<MessageDTO> messages) {
        for (int i = messages.size() - 1; i >= 0; i--) {
            MessageDTO m = messages.get(i);
            if ("user".equals(m.role())) {
                return m.content();
            }
        }
        return messages.get(messages.size() - 1).content();
    }

}

