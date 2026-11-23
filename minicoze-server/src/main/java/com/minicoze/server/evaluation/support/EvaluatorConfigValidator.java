package com.minicoze.server.evaluation.support;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.evaluation.evaluator.ScoreRanges;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 评估器 config 的落库前校验。
 *
 * <p>为什么不在 DTO 上用注解校验：两种类型的 config 字段完全不同，
 * 注解要么写两个 DTO 再按 type 分派（controller 变复杂），
 * 要么写一个大而全的类（一半字段永远为空，报错信息也说不清）。
 * 集中在这里校验，错误提示能具体到「缺 modelId」还是「代码里没有 evaluate 函数」。
 *
 * <p>校验通过后会把默认分数区间补齐再返回，避免库里出现 config 缺 scoreRange
 * 而执行时两边各自猜默认值。
 */
public final class EvaluatorConfigValidator {

    /** 模型评估默认 0–100（接口文档 §八 ⑥） */
    private static final BigDecimal MODEL_DEFAULT_MIN = BigDecimal.ZERO;
    private static final BigDecimal MODEL_DEFAULT_MAX = BigDecimal.valueOf(100);
    /** 代码评估默认 0–1：打分函数常写「通过/不通过」 */
    private static final BigDecimal CODE_DEFAULT_MIN = BigDecimal.ZERO;
    private static final BigDecimal CODE_DEFAULT_MAX = BigDecimal.ONE;

    private EvaluatorConfigValidator() {
    }

    /**
     * 校验并规范化 config。
     *
     * @return 补齐了默认 scoreRange 的新 Map（不修改入参）
     * @throws BusinessException 40000，附具体的字段级原因
     */
    public static Map<String, Object> validateAndNormalize(String type, Map<String, Object> config) {
        if (config == null) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "config 不能为空");
        }
        Map<String, Object> normalized = new LinkedHashMap<>(config);

        if ("model".equals(type)) {
            String modelId = str(config.get("modelId"));
            if (modelId == null || modelId.isBlank()) {
                throw new BusinessException(ErrorCode.PARAM_INVALID, "模型评估器缺少 modelId");
            }
            ParseSupport.parseId(modelId, "config.modelId");

            String prompt = str(config.get("prompt"));
            if (prompt == null || prompt.isBlank()) {
                throw new BusinessException(ErrorCode.PARAM_INVALID, "模型评估器缺少 prompt");
            }
            if (prompt.length() > 8000) {
                throw new BusinessException(ErrorCode.PARAM_INVALID, "prompt 最多 8000 字符");
            }
            if (!prompt.contains("{{actualOutput}}")) {
                // 不强制，但要能提醒：没有实际回答，模型只能瞎猜
                throw new BusinessException(ErrorCode.PARAM_INVALID,
                        "prompt 里必须包含 {{actualOutput}}，否则模型不知道要评什么");
            }
            fillRange(normalized, MODEL_DEFAULT_MIN, MODEL_DEFAULT_MAX);
        } else if ("code".equals(type)) {
            String language = str(config.get("language"));
            if (language == null || language.isBlank()) {
                throw new BusinessException(ErrorCode.PARAM_INVALID, "代码评估器缺少 language");
            }
            if (!"python".equalsIgnoreCase(language)) {
                throw new BusinessException(ErrorCode.PARAM_INVALID, "目前只支持 python");
            }
            normalized.put("language", "python");

            String code = str(config.get("code"));
            if (code == null || code.isBlank()) {
                throw new BusinessException(ErrorCode.PARAM_INVALID, "代码评估器缺少 code");
            }
            if (code.length() > 20000) {
                throw new BusinessException(ErrorCode.PARAM_INVALID, "code 最多 20000 字符");
            }
            if (!code.contains("def evaluate")) {
                throw new BusinessException(ErrorCode.PARAM_INVALID,
                        "打分代码必须定义 evaluate(input_text, expected_output, actual_output) 函数");
            }
            fillRange(normalized, CODE_DEFAULT_MIN, CODE_DEFAULT_MAX);
        } else {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "type 只能是 model 或 code");
        }
        return normalized;
    }

    /** 补默认区间，并校验 min &lt; max */
    private static void fillRange(Map<String, Object> config, BigDecimal defaultMin, BigDecimal defaultMax) {
        BigDecimal[] range;
        try {
            range = ScoreRanges.of(config, defaultMin, defaultMax);
        } catch (IllegalArgumentException ex) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "scoreRange 非法：" + ex.getMessage());
        }
        Map<String, Object> scoreRange = new LinkedHashMap<>();
        scoreRange.put("min", range[0]);
        scoreRange.put("max", range[1]);
        config.put("scoreRange", scoreRange);
    }

    private static String str(Object value) {
        return value == null ? null : String.valueOf(value);
    }
}
