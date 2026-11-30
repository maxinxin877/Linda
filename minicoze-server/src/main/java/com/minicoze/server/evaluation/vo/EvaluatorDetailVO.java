package com.minicoze.server.evaluation.vo;

import com.fasterxml.jackson.annotation.JsonFormat;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * 评估器详情：列表项 + config 全文（提示词或打分代码）。
 *
 * <p>config 原样透传前端，不在后端做结构转换 ——
 * 前端编辑表单与它一一对应，多一层转换只会多一处不一致。
 */
public record EvaluatorDetailVO(
        String id,
        String name,
        String type,
        String description,
        EvaluatorVO.ScoreRange scoreRange,
        Map<String, Object> config,
        @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss", timezone = "Asia/Shanghai")
        LocalDateTime createdAt,
        @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss", timezone = "Asia/Shanghai")
        LocalDateTime updatedAt
) {
}
