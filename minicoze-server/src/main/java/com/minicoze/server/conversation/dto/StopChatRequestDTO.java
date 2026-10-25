package com.minicoze.server.conversation.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/**
 * POST /conversations/chat/stop 入参（中断）。
 *
 * @param conversationId 会话 id，必填（Long 对应 DB 的 BIGINT，前端传字符串也不影响）
 * @param traceId        要中断的链路 id，必填。不用 conversationId 单独定位——一个会话
 *                       可能有多条并发链路，只给会话 id 无法确定停哪一条
 */
public record StopChatRequestDTO(

        @NotNull(message = "conversationId 不能为空")
        Long conversationId,

        @NotBlank(message = "traceId 不能为空")
        String traceId) {
}
