package com.minicoze.sdk.handler;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * 流式回调。7 个方法全是 default 空实现 —— 调用方只实现关心的那几个，
 * 不用被迫写一堆空方法。
 *
 * <p>⚠️ 回调在调用 {@code client.stream(...)} 的那个线程上同步执行，
 * 里面别做耗时操作，否则会阻塞读流。
 */
public interface StreamHandler {

    /** 流开始，含 messageId / traceId */
    default void onStart(JsonNode data) {
    }

    /** 增量文本，取 {@code data.path("delta").asText()} */
    default void onDelta(JsonNode data) {
    }

    /** 开始调工具，含 toolCallId / toolName */
    default void onToolCall(JsonNode data) {
    }

    /** 工具执行完，含 status / resultPreview / durationMs */
    default void onToolResult(JsonNode data) {
    }

    /** 命中知识库引用，含 docName / score / snippet */
    default void onReference(JsonNode data) {
    }

    /** 流结束，含 usage（token 用量）与 durationMs */
    default void onDone(JsonNode data) {
    }

    /** 流内错误（服务端降级成帧下发，不会抛异常） */
    default void onError(JsonNode data) {
    }
}
