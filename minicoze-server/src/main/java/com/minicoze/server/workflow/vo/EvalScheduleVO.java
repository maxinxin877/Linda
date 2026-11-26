package com.minicoze.server.workflow.vo;

import com.minicoze.server.workflow.entity.EvalScheduleEntity;
import java.time.LocalDateTime;

/**
 * 定时评测配置的返回体。
 *
 * lastRunId 用字符串回传：雪花 id 超过 JS 安全整数上限，前端拿到 number 会静默变值，
 * 拿它去查批次会查到别的记录（与项目里其他 id 字段同一口径）。
 */
public record EvalScheduleVO(
        String scheduleId,
        String datasetId,
        String name,
        int intervalMinutes,
        Integer maxFailures,
        boolean enabled,
        String lastRunId,
        LocalDateTime lastRunAt,
        LocalDateTime nextRunAt,
        LocalDateTime createdAt) {

    public static EvalScheduleVO of(EvalScheduleEntity entity) {
        return new EvalScheduleVO(
                entity.getId() == null ? null : String.valueOf(entity.getId()),
                entity.getDatasetId() == null ? null : String.valueOf(entity.getDatasetId()),
                entity.getName(),
                entity.getIntervalMinutes() == null ? 0 : entity.getIntervalMinutes(),
                entity.getMaxFailures(),
                !Boolean.FALSE.equals(entity.getEnabled()),
                entity.getLastRunId() == null ? null : String.valueOf(entity.getLastRunId()),
                entity.getLastRunAt(),
                entity.getNextRunAt(),
                entity.getCreatedAt());
    }
}
