package com.minicoze.server.workflow.vo;

import com.minicoze.server.workflow.entity.EvalDatasetEntity;
import java.time.LocalDateTime;

/**
 * 评测数据集视图。
 *
 * caseCount 是列表页最关心的数字（「这个集合有几条用例」），
 * 单独查一次聚合比让前端拉全量用例再数要省事得多。
 *
 * targetType=workflow 时 workflowId 有值、pluginId 为空；
 * targetType=plugin 时反过来。前端按 targetType 决定展示「工作流」还是「插件/工具」。
 */
public record EvalDatasetVO(
        String datasetId,
        String targetType,
        String workflowId,
        String pluginId,
        String toolCode,
        String name,
        String description,
        int caseCount,
        LocalDateTime createdAt
) {
    /**
     * 统一在这里把雪花 id 转字符串，避免每个调用点各写一遍。
     * 目标 id 一律取 target_id：V2.2.5 之后 workflow_id 只是历史字段。
     */
    public static EvalDatasetVO of(EvalDatasetEntity entity, int caseCount) {
        boolean plugin = "plugin".equals(entity.getTargetType());
        return new EvalDatasetVO(
                String.valueOf(entity.getId()),
                entity.getTargetType(),
                plugin ? null : str(entity.getTargetId()),
                plugin ? str(entity.getTargetId()) : null,
                plugin ? entity.getToolCode() : null,
                entity.getName(),
                entity.getDescription(),
                caseCount,
                entity.getCreatedAt());
    }

    private static String str(Long value) {
        return value == null ? null : String.valueOf(value);
    }
}
