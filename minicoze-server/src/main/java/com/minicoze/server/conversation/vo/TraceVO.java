package com.minicoze.server.conversation.vo;

import com.minicoze.server.common.constant.LocalTimeUtils;
import com.minicoze.server.conversation.entity.AgentTraceEntity;

 /**
 * 链路明细出参。
 *
 * 🔴 对外查询必须带 AND user_id = ?：
 * 见 AgentTraceMapper 的说明——内部回调刻意不带归属条件（user_id 就是要查出来的），
 * 但对外接口若复用那条 SQL，任何登录用户改一下 URL 里的 traceId 就能看别人的链路详情。
 *
 * 🔴 id 类字段用 Long：DB 层是 BIGINT。出参仍是字符串——
 * JacksonConfig 全局把 Long 序列化成字符串（防 JS 大数精度丢失），前端无感。
 */
public record TraceVO(
        String traceId,
        Long conversationId,
        Long agentId,
        Long userId,
        String parentTraceId,
        String traceSource,
        String status,
        String inputText,
        String modelName,
        Integer promptTokens,
        Integer completionTokens,
        Integer totalTokens,
        Integer llmCallCount,
        Integer toolCallCount,
        Integer referenceCount,
        Integer firstTokenMs,
        Integer durationMs,
        String errorCode,
        String errorMessage,
        String startedAt,
        String finishedAt) {

    public static TraceVO from(AgentTraceEntity e) {
        return new TraceVO(
                e.getTraceId(),
                e.getConversationId(),
                e.getAgentId(),
                e.getUserId(),
                e.getParentTraceId(),
                e.getTraceSource(),
                e.getStatus(),
                e.getInputText(),
                e.getModelName(),
                e.getPromptTokens(),
                e.getCompletionTokens(),
                e.getTotalTokens(),
                e.getLlmCallCount(),
                e.getToolCallCount(),
                e.getReferenceCount(),
                e.getFirstTokenMs(),
                e.getDurationMs(),
                e.getErrorCode(),
                e.getErrorMessage(),
                LocalTimeUtils.format(e.getStartedAt()),
                LocalTimeUtils.format(e.getFinishedAt()));
    }
}
