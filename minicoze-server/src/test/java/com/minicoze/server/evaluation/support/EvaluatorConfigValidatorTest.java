package com.minicoze.server.evaluation.support;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 评估器配置校验的单测。
 *
 * <p>校验拦在落库前，是为了让「配错了」在创建时就报出来，
 * 而不是等实验跑完一堆 failed 才发现。
 */
class EvaluatorConfigValidatorTest {

    // ==================== 模型评估 ====================

    @Test
    @DisplayName("模型评估器：缺 modelId 报 40000")
    void model_missingModelId() {
        Map<String, Object> config = new HashMap<>();
        config.put("prompt", "评 {{actualOutput}}");
        BusinessException ex = assertThrows(BusinessException.class,
                () -> EvaluatorConfigValidator.validateAndNormalize("model", config));
        assertEquals(ErrorCode.PARAM_INVALID.getCode(), ex.getCode());
        assertTrue(ex.getMessage().contains("modelId"));
    }

    @Test
    @DisplayName("模型评估器：缺 prompt 报 40000")
    void model_missingPrompt() {
        Map<String, Object> config = new HashMap<>();
        config.put("modelId", "2119381890569338881");
        BusinessException ex = assertThrows(BusinessException.class,
                () -> EvaluatorConfigValidator.validateAndNormalize("model", config));
        assertTrue(ex.getMessage().contains("prompt"));
    }

    @Test
    @DisplayName("模型评估器：prompt 里没有 {{actualOutput}} 会被拒")
    void model_promptWithoutPlaceholder() {
        Map<String, Object> config = new HashMap<>();
        config.put("modelId", "2119381890569338881");
        config.put("prompt", "随便打个分");
        BusinessException ex = assertThrows(BusinessException.class,
                () -> EvaluatorConfigValidator.validateAndNormalize("model", config));
        assertTrue(ex.getMessage().contains("actualOutput"));
    }

    @Test
    @DisplayName("模型评估器：合法配置通过，并补上默认区间 0–100")
    @SuppressWarnings("unchecked")
    void model_valid_fillsDefaultRange() {
        Map<String, Object> config = new HashMap<>();
        config.put("modelId", "2119381890569338881");
        config.put("prompt", "评 {{actualOutput}}");

        Map<String, Object> normalized = EvaluatorConfigValidator.validateAndNormalize("model", config);
        Map<String, Object> range = (Map<String, Object>) normalized.get("scoreRange");
        assertEquals("0", String.valueOf(range.get("min")));
        assertEquals("100", String.valueOf(range.get("max")));
    }

    @Test
    @DisplayName("模型评估器：modelId 不是数字时报 40000")
    void model_nonNumericModelId() {
        Map<String, Object> config = new HashMap<>();
        config.put("modelId", "abc");
        config.put("prompt", "评 {{actualOutput}}");
        assertThrows(BusinessException.class,
                () -> EvaluatorConfigValidator.validateAndNormalize("model", config));
    }

    // ==================== 代码评估 ====================

    @Test
    @DisplayName("代码评估器：language 不是 python 被拒")
    void code_wrongLanguage() {
        Map<String, Object> config = new HashMap<>();
        config.put("language", "javascript");
        config.put("code", "def evaluate(a,b,c): return 1, ''");
        BusinessException ex = assertThrows(BusinessException.class,
                () -> EvaluatorConfigValidator.validateAndNormalize("code", config));
        assertTrue(ex.getMessage().contains("python"));
    }

    @Test
    @DisplayName("代码评估器：缺 evaluate 函数被拒")
    void code_missingEvaluate() {
        Map<String, Object> config = new HashMap<>();
        config.put("language", "python");
        config.put("code", "def score(a, b, c): return 1, ''");
        BusinessException ex = assertThrows(BusinessException.class,
                () -> EvaluatorConfigValidator.validateAndNormalize("code", config));
        assertTrue(ex.getMessage().contains("evaluate"));
    }

    @Test
    @DisplayName("代码评估器：合法配置通过，并补上默认区间 0–1")
    @SuppressWarnings("unchecked")
    void code_valid_fillsDefaultRange() {
        Map<String, Object> config = new HashMap<>();
        config.put("language", "python");
        config.put("code", "def evaluate(input_text, expected_output, actual_output):\n    return 1, 'ok'");

        Map<String, Object> normalized = EvaluatorConfigValidator.validateAndNormalize("code", config);
        Map<String, Object> range = (Map<String, Object>) normalized.get("scoreRange");
        assertEquals("0", String.valueOf(range.get("min")));
        assertEquals("1", String.valueOf(range.get("max")));
        // language 统一成小写，免得 Python / PYTHON 各写各的
        assertEquals("python", normalized.get("language"));
    }

    @Test
    @DisplayName("代码评估器：空代码被拒")
    void code_blankCode() {
        Map<String, Object> config = new HashMap<>();
        config.put("language", "python");
        config.put("code", "   ");
        assertThrows(BusinessException.class,
                () -> EvaluatorConfigValidator.validateAndNormalize("code", config));
    }

    // ==================== 通用 ====================

    @Test
    @DisplayName("config 为 null 报 40000")
    void nullConfig() {
        assertThrows(BusinessException.class,
                () -> EvaluatorConfigValidator.validateAndNormalize("model", null));
    }

    @Test
    @DisplayName("未知 type 报 40000")
    void unknownType() {
        assertThrows(BusinessException.class,
                () -> EvaluatorConfigValidator.validateAndNormalize("xx", Map.of()));
    }

    @Test
    @DisplayName("非法区间（min >= max）在创建阶段就拦下")
    void invalidScoreRange() {
        Map<String, Object> config = new HashMap<>();
        config.put("language", "python");
        config.put("code", "def evaluate(a, b, c):\n    return 1, 'ok'");
        config.put("scoreRange", Map.of("min", 5, "max", 1));
        assertThrows(BusinessException.class,
                () -> EvaluatorConfigValidator.validateAndNormalize("code", config));
    }
}
