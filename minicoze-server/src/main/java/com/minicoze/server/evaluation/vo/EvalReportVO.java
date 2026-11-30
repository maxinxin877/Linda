package com.minicoze.server.evaluation.vo;

import com.fasterxml.jackson.annotation.JsonFormat;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 实验报告：与详情同源，但按「问题优先」重排，前端可直接渲染成报告页。
 *
 * <p>{@code worstItems} 得分最低的条目（默认前 10，低分在前）；
 * {@code failedItems} 执行失败的条目，前端置顶展示。
 */
public record EvalReportVO(
        String experimentId,
        String name,
        String datasetName,
        String agentName,
        String status,
        @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss", timezone = "Asia/Shanghai")
        LocalDateTime finishedAt,
        Summary summary,
        List<ItemBrief> worstItems,
        List<ItemBrief> failedItems
) {
    public record Summary(
            int totalItems,
            int scoredItems,
            int failedItems,
            BigDecimal averageScore,
            List<EvaluatorSummary> evaluatorSummaries
    ) {
    }

    /** 单个评估器的横向汇总 */
    public record EvaluatorSummary(
            String evaluatorId,
            String evaluatorName,
            String evaluatorType,
            BigDecimal averageScore,
            int scoredItems,
            int failedItems
    ) {
    }

    /** 报告里的条目摘要：不带全部评估结果，只带这一条的各项得分 */
    public record ItemBrief(
            String itemId,
            String input,
            String actualOutput,
            String status,
            String errorCode,
            String errorMessage,
            BigDecimal minNormalizedScore,
            List<ScoreBrief> scores
    ) {
    }

    public record ScoreBrief(
            String evaluatorName,
            BigDecimal score,
            BigDecimal scoreRangeMin,
            BigDecimal scoreRangeMax,
            String reason,
            String status
    ) {
    }
}
