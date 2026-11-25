package com.minicoze.server.evaluation.evaluator;

import java.math.BigDecimal;
import java.util.Map;

/**
 * 评估器分数区间的读取。
 *
 * <p>默认值按类型不同（接口文档 §八 ⑥）：模型评估 0–100 更直观，
 * 代码评估常写成 0/1 通过与否。区间缺失时用调用方传进来的默认值。
 */
public final class ScoreRanges {

    private ScoreRanges() {
    }

    /**
     * @return {@code [min, max]}
     * @throws IllegalArgumentException min 或 max 不是数字、或 min >= max
     */
    public static BigDecimal[] of(Map<String, Object> config, BigDecimal defaultMin, BigDecimal defaultMax) {
        Object rangeObj = config == null ? null : config.get("scoreRange");
        if (!(rangeObj instanceof Map<?, ?> range)) {
            return new BigDecimal[]{defaultMin, defaultMax};
        }
        BigDecimal min = toDecimal(range.get("min"), defaultMin);
        BigDecimal max = toDecimal(range.get("max"), defaultMax);
        if (min.compareTo(max) >= 0) {
            throw new IllegalArgumentException("scoreRange.min 必须小于 max");
        }
        return new BigDecimal[]{min, max};
    }

    private static BigDecimal toDecimal(Object value, BigDecimal fallback) {
        if (value == null) {
            return fallback;
        }
        if (value instanceof Number number) {
            return new BigDecimal(number.toString());
        }
        String text = String.valueOf(value).trim();
        if (text.isEmpty()) {
            return fallback;
        }
        return new BigDecimal(text);
    }
}
