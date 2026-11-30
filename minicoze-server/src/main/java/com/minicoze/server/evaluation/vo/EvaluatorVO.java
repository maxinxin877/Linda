package com.minicoze.server.evaluation.vo;

import com.fasterxml.jackson.annotation.JsonFormat;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 评估器列表项。
 *
 * <p>刻意**不含 config**：提示词与打分代码正文很长，列表页用不上，
 * 详情接口 {@link EvaluatorDetailVO} 才返回。
 */
public record EvaluatorVO(
        String id,
        String name,
        String type,
        String description,
        ScoreRange scoreRange,
        @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss", timezone = "Asia/Shanghai")
        LocalDateTime createdAt
) {
    /** 分数区间；模型评估默认 0–100，代码评估默认 0–1 */
    public record ScoreRange(BigDecimal min, BigDecimal max) {
    }
}
