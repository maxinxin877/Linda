package com.minicoze.server.workflow.vo;

import java.time.LocalDateTime;

/**
 * 一次批量评测的进度与汇总。
 *
 * passRate 由后端算：前端各自写「通过数/总数」的除法，迟早出现除零或口径不一
 * （skipped 到底进不进分母）的问题。这里固定口径：分母只算真正跑过的用例。
 *
 * targetType 决定 workflowId / pluginId 哪个有值：插件评测没有工作流，
 * 老字段保持可空，避免前端为了「有没有值」再写一套判断。
 */
public record EvalRunVO(
        String evalRunId,
        String datasetId,
        String targetType,
        String workflowId,
        String pluginId,
        String toolCode,
        Integer workflowVersion,
        String status,
        int total,
        int passed,
        int failed,
        int skipped,
        double passRate,
        long totalTokens,
        String haltedReason,
        LocalDateTime startedAt,
        LocalDateTime endedAt
) {
}
