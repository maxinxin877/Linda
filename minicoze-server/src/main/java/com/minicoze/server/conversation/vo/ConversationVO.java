package com.minicoze.server.conversation.vo;

import java.time.LocalDateTime;

import com.minicoze.server.common.constant.LocalTimeUtils;
import com.minicoze.server.conversation.entity.ConversationEntity;

 /**
 * 单个会话出参。
 *
 * 🔴 id / agentId 用 Long：DB 层是 BIGINT。
 * 出参仍是字符串——JacksonConfig 全局把 Long 序列化成字符串（防 JS 大数精度丢失），
 * 前端拿到的形态与之前完全一致，无感。
 * 时间统一带 +08:00 偏移（见 LocalTimeUtils），前端不要再做时区转换。
 *
 * @param lastTraceId 最近一次链路 id，无则为 null
 */
public record ConversationVO(
        Long id,
        Long agentId,
        String title,
        Boolean isPreview,
        String createdAt,
        String updatedAt,
        String lastTraceId) {

    /** 从实体转换：只搬运不计算，时间格式化统一走 {@link LocalTimeUtils} */
    public static ConversationVO from(ConversationEntity e) {
        return new ConversationVO(
                e.getId(),
                e.getAgentId(),
                e.getTitle(),
                e.getIsPreview(),
                LocalTimeUtils.format(e.getCreatedAt()),
                LocalTimeUtils.format(e.getUpdatedAt()),
                e.getLastTraceId());
    }

    /** 便捷重载：直接传实体各字段，避免先new Entity */
    public static ConversationVO of(Long id, Long agentId, String title, Boolean isPreview,
                                    LocalDateTime createdAt, LocalDateTime updatedAt, String lastTraceId) {
        return new ConversationVO(id, agentId, title, isPreview,
                LocalTimeUtils.format(createdAt), LocalTimeUtils.format(updatedAt), lastTraceId);
    }
}
