package com.minicoze.server.evaluation.vo;

import com.fasterxml.jackson.annotation.JsonFormat;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 实验列表项。
 *
 * <p>四个计数口径别混（接口文档 §5.14）：
 * {@code totalItems} 条目总数、{@code scoredItems} 成功出分、
 * {@code failedItems} 执行失败、{@code averageScore} 已归一化到 0–1。
 */
public record ExperimentVO(
        String id,
        String name,
        String datasetId,
        String datasetName,
        String agentId,
        String publishedVersionId,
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
        @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss", timezone = "Asia/Shanghai")
        LocalDateTime createdAt
) {
}
