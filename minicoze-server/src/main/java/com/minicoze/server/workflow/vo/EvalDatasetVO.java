package com.minicoze.server.workflow.vo;

import java.time.LocalDateTime;

/**
 * 评测数据集视图。
 *
 * caseCount 是列表页最关心的数字（「这个集合有几条用例」），
 * 单独查一次聚合比让前端拉全量用例再数要省事得多。
 */
public record EvalDatasetVO(
        String datasetId,
        String workflowId,
        String name,
        String description,
        int caseCount,
        LocalDateTime createdAt
) {
    /** 统一在这里把雪花 id 转字符串，避免每个调用点各写一遍。 */
    public static EvalDatasetVO of(Long datasetId, Long workflowId, String name, String description,
                                   int caseCount, LocalDateTime createdAt) {
        return new EvalDatasetVO(String.valueOf(datasetId), String.valueOf(workflowId),
                name, description, caseCount, createdAt);
    }
}
