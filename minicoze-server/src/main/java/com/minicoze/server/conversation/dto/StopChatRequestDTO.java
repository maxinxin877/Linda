package com.minicoze.server.conversation.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * POST /conversations/chat/stop 入参（中断）。
 *
 * @param conversationId 会话 id，必填（Long 对应 DB 的 BIGINT，前端传字符串也不影响）
 * @param traceId        要中断的链路 id，必填。不用 conversationId 单独定位——一个会话
 *                       可能有多条并发链路，只给会话 id 无法确定停哪一条
 */
@Schema(description = "中断流式对话请求体")
public record StopChatRequestDTO(

        @NotNull(message = "conversationId 不能为空")
        @Schema(description = "会话 id", requiredMode = Schema.RequiredMode.REQUIRED,
                example = "1900000000000001001")
        Long conversationId,

        @NotBlank(message = "traceId 不能为空")
        @Schema(description = "要中断的链路 id（32 位小写 hex），取自 start 帧或响应头 X-Trace-Id",
                requiredMode = Schema.RequiredMode.REQUIRED,
                example = "9f2c1a4b6d8e0f3a5b7c9d1e2f4a6b8c")
        String traceId) {
}
