package com.minicoze.server.evaluation.evaluator;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 分数区间读取的单测。
 *
 * <p>区间存在的意义是让不同量纲的评估器能合到一个平均分里：
 * 一个 0–100 的和一个 0–1 的直接平均，后者会被完全压掉。
 */
class ScoreRangesTest {

    private static final BigDecimal ZERO = BigDecimal.ZERO;
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    @Test
    @DisplayName("没配 scoreRange 时用调用方给的默认值")
    void defaultsWhenMissing() {
        BigDecimal[] range = ScoreRanges.of(Map.of(), ZERO, HUNDRED);
        assertEquals(0, range[0].compareTo(ZERO));
        assertEquals(0, range[1].compareTo(HUNDRED));
    }

    @Test
    @DisplayName("config 为 null 时也用默认值，不抛 NPE")
    void defaultsWhenConfigNull() {
        BigDecimal[] range = ScoreRanges.of(null, ZERO, BigDecimal.ONE);
        assertEquals(0, range[1].compareTo(BigDecimal.ONE));
    }

    @Test
    @DisplayName("自定义区间按配置读取")
    void customRange() {
        Map<String, Object> config = new HashMap<>();
        config.put("scoreRange", Map.of("min", 1, "max", 5));
        BigDecimal[] range = ScoreRanges.of(config, ZERO, HUNDRED);
        assertEquals(0, range[0].compareTo(BigDecimal.ONE));
        assertEquals(0, range[1].compareTo(BigDecimal.valueOf(5)));
    }

    @Test
    @DisplayName("只配了 min 时 max 用默认值")
    void partialRange() {
        Map<String, Object> config = new HashMap<>();
        config.put("scoreRange", Map.of("min", 10));
        BigDecimal[] range = ScoreRanges.of(config, ZERO, HUNDRED);
        assertEquals(0, range[0].compareTo(BigDecimal.TEN));
        assertEquals(0, range[1].compareTo(HUNDRED));
    }

    @Test
    @DisplayName("min >= max 视为非法，创建时就该拦下")
    void invalidRange() {
        Map<String, Object> config = new HashMap<>();
        config.put("scoreRange", Map.of("min", 100, "max", 0));
        assertThrows(IllegalArgumentException.class,
                () -> ScoreRanges.of(config, ZERO, HUNDRED));
    }

    @Test
    @DisplayName("小数区间（0–1 的代码评估常用）正常解析")
    void decimalRange() {
        Map<String, Object> config = new HashMap<>();
        config.put("scoreRange", Map.of("min", 0.0, "max", 1.0));
        BigDecimal[] range = ScoreRanges.of(config, ZERO, HUNDRED);
        assertEquals(0, range[1].compareTo(BigDecimal.ONE));
    }
}
