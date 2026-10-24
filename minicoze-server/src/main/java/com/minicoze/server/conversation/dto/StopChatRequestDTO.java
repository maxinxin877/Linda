package com.minicoze.server.conversation.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/**
 * POST /conversations/chat/stop 入参（中断）。
 *
 * 🔴 conversationId 用 Long：DB 层是 BIGINT。浏览器传来的字符串能被 Jackson
 * 自动转成 Long，转出去又变回字符串——对前端无感。
 *
 * @param conversationId 会话 id，必填
 * @param traceId        要中断的链路 id，必填。
 *                       不用 conversationId 单独定位——一个会话可能有多条并发链路，
 *                       只给会话 id 无法确定停哪一条
 */
public record StopChatRequestDTO(

        @NotNull(message = "conversationId 不能为空")
        Long conversationId,

        @NotBlank(message = "traceId 不能为空")
        String traceId) {
}
