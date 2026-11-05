package com.minicoze.server.openapi.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.openapi.AgentSseFrame;
import org.junit.jupiter.api.Test;
import org.springframework.http.codec.ServerSentEvent;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 上游帧到对外帧的转换。
 *
 * 这组用例锁的是 P0-2：toFrame 用 null 表示丢弃（空帧、脏帧、思维链、未知类型），
 * 一旦把管道写成 {@code map(...).filter(非null)}，Reactor 会在遇到第一帧思维链时
 * 抛 "The mapper returned a null value"，整条流当场终止，对外的表现是 502 / error 帧。
 *
 * 真实上游 69 个 token 帧里有 45 帧 reasoning=true，所以这不是边界情况而是常态。
 */
class HttpAgentRunServiceImplFrameTest {

    private final HttpAgentRunServiceImpl service = new HttpAgentRunServiceImpl(
            "http://127.0.0.1:8080", "unit-test-token", 5_000L, new ObjectMapper());

    @Test
    void reasoningBlankDirtyAndUnknownFramesAreDroppedWithoutFailingTheStream() {
        Flux<ServerSentEvent<String>> upstream = Flux.just(
                sse("start", "{\"code\":0,\"data\":{\"type\":\"start\",\"data\":{\"traceId\":\"up-1\"}}}"),
                // 思维链：第一帧就撞上「丢弃」，旧实现会在这里抛 NPE
                sse("token", "{\"code\":0,\"data\":{\"type\":\"token\",\"data\":{\"text\":\"想\",\"reasoning\":true}}}"),
                sse("token", "{\"code\":0,\"data\":{\"type\":\"token\",\"data\":{\"text\":\"一\",\"reasoning\":true}}}"),
                // 空 data（心跳注释之类）
                sse("ping", ""),
                // 脏帧
                sse("token", "not-a-json"),
                // 正文
                sse("token", "{\"code\":0,\"data\":{\"type\":\"token\",\"data\":{\"text\":\"你好\"}}}"),
                // 未知类型
                sse("weird", "{\"code\":0,\"data\":{\"type\":\"weird\",\"data\":{}}}"),
                sse("done", "{\"code\":0,\"data\":{\"type\":\"done\",\"data\":{\"totalTokens\":9}}}"));

        List<AgentSseFrame> frames = service.toFrames(upstream, new AtomicInteger())
                .collectList()
                .block();

        // 只剩 start / 正文 token / done 三帧
        assertEquals(3, frames.size());
        assertEquals("start", frames.get(0).event());
        assertEquals("token", frames.get(1).event());
        assertTrue(frames.get(1).json().contains("你好"), "正文必须保留");
        assertEquals("done", frames.get(2).event());
    }

    @Test
    void reasoningTextNeverLeaksIntoTokenFrames() {
        Flux<ServerSentEvent<String>> upstream = Flux.just(
                sse("token", "{\"code\":0,\"data\":{\"type\":\"token\",\"data\":{\"text\":\"内部推理\",\"reasoning\":true}}}"));

        List<AgentSseFrame> frames = service.toFrames(upstream, new AtomicInteger())
                .collectList()
                .block();

        assertTrue(frames.isEmpty(), "思维链不能出现在下发帧里，否则客户端会把它当正文拼进回答");
    }

    @Test
    void referenceFramesGetIncreasingIndex() {
        Flux<ServerSentEvent<String>> upstream = Flux.just(
                sse("reference", "{\"code\":0,\"data\":{\"type\":\"reference\",\"data\":{\"documentName\":\"a.pdf\"}}}"),
                sse("reference", "{\"code\":0,\"data\":{\"type\":\"reference\",\"data\":{\"documentName\":\"b.pdf\"}}}"));

        List<AgentSseFrame> frames = service.toFrames(upstream, new AtomicInteger())
                .collectList()
                .block();

        assertEquals(2, frames.size());
        assertTrue(frames.get(0).json().contains("\"index\":0"));
        assertTrue(frames.get(1).json().contains("\"index\":1"));
    }

    private ServerSentEvent<String> sse(String event, String data) {
        return ServerSentEvent.<String>builder().event(event).data(data).build();
    }
}
