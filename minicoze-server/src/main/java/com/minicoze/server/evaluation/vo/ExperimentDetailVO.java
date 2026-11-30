package com.minicoze.server.evaluation.vo;

import com.fasterxml.jackson.annotation.JsonFormat;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 实验详情：在列表项基础上加逐条得分。
 *
 * <p>两层 status 不要混：
 * <ul>
 *   <li>条目级 {@code status}：智能体调用是否成功（scored / failed）</li>
 *   <li>评估结果级 {@code status}：该评估器对这一条是否成功（scored / failed）</li>
 * </ul>
 * 条目 failed 时不产生任何评估结果行；条目 scored 但某个评估器报错，
 * 只该评估结果 failed，其他评估器照常出分。
 */
public record ExperimentDetailVO(
        String id,
        String name,
        String datasetId,
        String datasetName,
        String agentId,
        String publishedVersionId,
        /**
         * 发布版本号（如 3 对应 v3）。19 位版本 ID 对用户没有意义，
         * 前端要展示就展示这个；为 null 说明查不到版本记录（老数据）。
         */
        Integer publishedVersionNo,
        String caseId,
        String agentName,
        List<String> evaluatorIds,
        String status,
        int totalItems,
        int scoredItems,
        int failedItems,
        BigDecimal averageScore,
        String errorMessage,
        @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss", timezone = "Asia/Shanghai")
        LocalDateTime startedAt,
        @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss", timezone = "Asia/Shanghai")
        LocalDateTime finishedAt,
        List<ItemVO> items
) {
    public record ItemVO(
            String itemId,
            String input,
            String expectedOutput,
            String actualOutput,
            String status,
            Integer durationMs,
            Integer tokens,
            String traceId,
            String errorCode,
            String errorMessage,
            List<ScoreVO> scores
    ) {
    }

    public record ScoreVO(
            String evaluatorId,
            String evaluatorName,
            String evaluatorType,
            BigDecimal score,
            EvaluatorVO.ScoreRange scoreRange,
            String reason,
            String status,
            String errorMessage
    ) {
    }
}
