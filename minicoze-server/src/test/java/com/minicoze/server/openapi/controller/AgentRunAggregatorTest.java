package com.minicoze.server.openapi.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.openapi.AgentSseFrame;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * /run 聚合器对上游 error 帧的翻译。
 *
 * 锁的是 P1-1：上游业务码携带「谁的错」——40400 表示 Agent 不存在（不可重试），
 * 502/504 表示上游故障（可重试）。一律压成 50201 会让 SDK 的 RetryPolicy
 * 把不可重试的 404 当成可重试的上游故障反复重试。
 */
class AgentRunAggregatorTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void upstreamNotFoundIsMappedTo404InsteadOf502() {
        AgentRunController.RunAggregator aggregator =
                new AgentRunController.RunAggregator(objectMapper, "1", "trace-out");

        BusinessException ex = assertThrows(BusinessException.class, () -> aggregator.accept(
                new AgentSseFrame("error",
                        "{\"code\":40400,\"message\":\"资源不存在\",\"traceId\":\"up-1\"}")));

        assertEquals(ErrorCode.NOT_FOUND, ex.getErrorCode());
        assertEquals(404, ex.getErrorCode().getHttpStatus());
        assertEquals("资源不存在", ex.getMessage());
    }

    @Test
    void upstreamErrorCodeIsPreservedWhenMappable() {
        AgentRunController.RunAggregator aggregator =
                new AgentRunController.RunAggregator(objectMapper, "1", "trace-out");

        BusinessException ex = assertThrows(BusinessException.class, () -> aggregator.accept(
                new AgentSseFrame("error", "{\"code\":50201,\"message\":\"上游挂了\"}")));

        assertEquals(ErrorCode.UPSTREAM_ERROR, ex.getErrorCode());
    }

    @Test
    void unmappableUpstreamCodeFallsBackToUpstreamError() {
        AgentRunController.RunAggregator aggregator =
                new AgentRunController.RunAggregator(objectMapper, "1", "trace-out");

        // 上游新增了本项目没有的码：不能当作成功，也不能丢失「是上游出错」这一信息
        BusinessException ex = assertThrows(BusinessException.class, () -> aggregator.accept(
                new AgentSseFrame("error", "{\"code\":59999,\"message\":\"未知上游错误\"}")));

        assertEquals(ErrorCode.UPSTREAM_ERROR, ex.getErrorCode());
        assertEquals("未知上游错误", ex.getMessage());
    }

    @Test
    void normalFramesDoNotThrow() {
        AgentRunController.RunAggregator aggregator =
                new AgentRunController.RunAggregator(objectMapper, "1", "trace-out");

        aggregator.accept(new AgentSseFrame("start",
                "{\"traceId\":\"up-1\",\"messageId\":null,\"seq\":1}"));
        aggregator.accept(new AgentSseFrame("token", "{\"delta\":\"你好\"}"));
        aggregator.accept(new AgentSseFrame("done",
                "{\"promptTokens\":1,\"completionTokens\":2,\"totalTokens\":3,"
                        + "\"ttftMs\":10,\"durationMs\":20}"));

        // 走到这里说明正常流没有被错误码映射误伤
        assertEquals("up-1", aggregator.upstreamTraceId());
    }
}
