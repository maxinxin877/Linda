package com.minicoze.server.conversation.dto;

import com.minicoze.server.common.exception.AgentRuntimeContext;

/**
 * 链路 B 请求包装：context + 限流参数。
 *
 * 与 {@link AgentRuntimeContext} 分开的原因：context 是「对话上下文」，本类是「一次执行请求」
 * ——后者多出超时与工具调用上限这类执行约束，不该污染上下文契约。
 *
 * @param context        对话上下文（跨进程契约）
 * @param toolCallLimit  工具调用轮数上限，默认 3。有限制是防死循环——LLM 可能反复调同一个
 *                       工具直到超 token，无上限会把服务打满
 * @param timeoutSeconds 执行超时秒数，默认 300。需与 SseEmitter 超时对齐
 */
public record AgentRunRequestDTO(
        AgentRuntimeContext context,
        Integer toolCallLimit,
        Integer timeoutSeconds) {

    public static final int DEFAULT_TOOL_CALL_LIMIT = 3;
    public static final int DEFAULT_TIMEOUT_SECONDS = 300;

    /** 工具调用轮数上限；null 或非正数时用默认 3 */
    public int toolCallLimitOrDefault() {
        return (toolCallLimit == null || toolCallLimit < 1) ? DEFAULT_TOOL_CALL_LIMIT : toolCallLimit;
    }

    /** 超时秒数；null 或非正数时用默认 300 */
    public int timeoutSecondsOrDefault() {
        return (timeoutSeconds == null || timeoutSeconds < 1) ? DEFAULT_TIMEOUT_SECONDS : timeoutSeconds;
    }
}
