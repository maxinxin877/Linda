package com.minicoze.server.conversation.vo;

import com.minicoze.server.common.constant.LocalTimeUtils;
import com.minicoze.server.conversation.entity.MessageEntity;

 /**
 * 单条消息出参。
 *
 * 🔴 id / conversationId 用 Long：DB 层是 BIGINT。
 * 出参仍是字符串——JacksonConfig 全局把 Long 序列化成字符串（防 JS 大数精度丢失），
 * 前端拿到的形态与之前完全一致，无感。
 *
 * @param seq 会话内序号。前端必须按 seq 排序——不能用 createdAt：
 *   TIMESTAMP 不写精度，一次发送的三行写入会撞时刻（见 message 表 seq 列注释）
 */
public record MessageVO(
        Long id,
        Long conversationId,
        String traceId,
        String role,
        String content,
        String model,
        Integer seq,
        String status,
        String createdAt,
        Integer latencyMs,
        Integer ttftMs,
        String errorMessage) {

    public static MessageVO from(MessageEntity e) {
        return new MessageVO(
                e.getId(),
                e.getConversationId(),
                e.getTraceId(),
                e.getRole(),
                e.getContent(),
                e.getModel(),
                e.getSeq(),
                e.getStatus(),
                LocalTimeUtils.format(e.getCreatedAt()),
                e.getLatencyMs(),
                e.getTtftMs(),
                e.getErrorMessage());
    }
}
