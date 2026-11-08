package com.minicoze.server.conversation.vo;

import java.time.LocalDateTime;
import java.util.List;

import com.minicoze.server.common.constant.LocalTimeUtils;
import com.minicoze.server.conversation.entity.ConversationEntity;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 回收站条目。
 *
 * 比普通会话多带 deletedAt 与剩余可恢复天数：用户最关心的是「我还有多久能找回它」，
 * 这个数字如果留给前端算，就得把保留期配置也下发给前端，两边容易漂。
 * 服务端算好直接给。
 */
@Schema(description = "回收站中的会话")
public record RecycleBinItemVO(

        @Schema(description = "会话 id（出参是字符串，防 JS 精度丢失）")
        Long id,

        @Schema(description = "所属 Agent id")
        Long agentId,

        @Schema(description = "会话标题，删除前最后使用的标题")
        String title,

        @Schema(description = "进入回收站的时间，ISO-8601 带 +08:00 偏移")
        String deletedAt,

        @Schema(description = "执行删除的用户 id。当前场景下恒为本人，保留给将来的协作/管理员删除")
        Long deletedBy,

        @Schema(description = "剩余可恢复天数。0 表示已到期，下一次清理任务会处理掉", example = "23")
        int remainingDays) {

    /**
     * 由实体与保留期换算出参。
     *
     * 到期时刻 = deletedAt + retentionDays。
     *
     * 为什么用 toLocalDate 相减而不是 Duration 按小时算：
     * Duration 会把「昨天删的、保留 30 天」算成 28.99 天，向下取整后显示 28，
     * 用户看到的天数比实际少一天。这里按「日期」算整天数，
     * 再单独判断「剩余不足一天」的情况。
     */
    public static RecycleBinItemVO of(ConversationEntity entity, int retentionDays) {
        int remaining = 0;
        if (entity.getDeletedAt() != null) {
            LocalDateTime now = LocalDateTime.now();
            LocalDateTime expireAt = entity.getDeletedAt().plusDays(Math.max(retentionDays, 1));
            if (expireAt.isAfter(now)) {
                // 按日期差算整天数；当天到期但还没到期时刻的，显示 0 而不是负数
                long days = java.time.temporal.ChronoUnit.DAYS.between(
                        now.toLocalDate(), expireAt.toLocalDate());
                remaining = (int) Math.max(days, 0);
            }
        }
        return new RecycleBinItemVO(
                entity.getId(),
                entity.getAgentId(),
                entity.getTitle(),
                LocalTimeUtils.format(entity.getDeletedAt()),
                entity.getDeletedBy(),
                remaining);
    }
}
