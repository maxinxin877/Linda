package com.minicoze.server.conversation.vo;

import java.time.LocalDateTime;

import com.minicoze.server.common.constant.LocalTimeUtils;
import com.minicoze.server.conversation.entity.ConversationEntity;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 单个会话出参。
 *
 * id / agentId 用 Long（DB 是 BIGINT），但出参仍是字符串——JacksonConfig 全局把 Long
 * 序列化成字符串防 JS 精度丢失。
 *
 * 时间字段是字符串而不是 Long：统一由 {@link LocalTimeUtils} 格式化成带 +08:00 偏移的
 * {@code yyyy-MM-dd'T'HH:mm:ss+08:00}，不是毫秒时间戳。前端不要按数字解析。
 */
@Schema(description = "会话信息")
public record ConversationVO(

        @Schema(description = "会话 id（出参是字符串，防 JS 精度丢失）", example = "1900000000000001001")
        Long id,

        @Schema(description = "所属 Agent id", example = "1900000000000002001")
        Long agentId,

        @Schema(description = "会话标题。新建首轮由服务端异步生成（取首句前 30 字），可重命名", example = "向量数据库入门讨论")
        String title,

        @Schema(description = "是否预览态会话。true 表示草稿试聊产生，默认不出现在会话列表里，但按 id 仍可访问")
        Boolean isPreview,

        @Schema(description = "创建时间，ISO-8601 带 +08:00 偏移（字符串，不是毫秒时间戳）",
                example = "2026-10-28T14:30:05+08:00")
        String createdAt,

        @Schema(description = "最后更新时间，同 createdAt 格式。会话列表按它倒序",
                example = "2026-10-28T15:02:41+08:00")
        String updatedAt,

        @Schema(description = "最近一次对话的链路 id（32 位小写 hex），从未对话过则为 null")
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