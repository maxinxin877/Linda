package com.minicoze.server.evaluation.evaluator;

import com.minicoze.server.evaluation.support.EvalChatClient;
import com.minicoze.server.evaluation.support.ParseSupport;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.Map;

/**
 * 模型评估器：让 LLM 按用户写的提示词给回答打分。
 *
 * <p>占位符替换是纯文本的，不做模板引擎：
 * 只有三个变量（{@code {{input}}} / {@code {{expectedOutput}}} / {@code {{actualOutput}}}），
 * 引一个模板引擎反而让用户以为能写条件、循环，实际不支持。
 *
 * <p>越界分数**裁剪**而不报错：模型偶尔会给出 105 或 -5，
 * 这与「评估器坏了」不是一回事，裁进区间比让整条判失败更有用。
 */
@Component
public class ModelEvaluatorRunner {

    private final EvalChatClient chatClient;

    public ModelEvaluatorRunner(EvalChatClient chatClient) {
        this.chatClient = chatClient;
    }

    /**
     * @throws EvaluatorException 模型调用失败、输出里解析不出分数
     */
    public Result evaluate(Map<String, Object> config,
                           String inputText,
                           String expectedOutput,
                           String actualOutput) {
        String modelId = str(config.get("modelId"));
        if (modelId == null || modelId.isBlank()) {
            throw new EvaluatorException("评估器缺少 modelId");
        }
        String promptTemplate = str(config.get("prompt"));
        if (promptTemplate == null || promptTemplate.isBlank()) {
            throw new EvaluatorException("评估器缺少 prompt");
        }

        String prompt = fill(promptTemplate, inputText, expectedOutput, actualOutput);
        String answer;
        try {
            answer = chatClient.complete(modelId, prompt);
        } catch (EvalChatClient.EvalChatException ex) {
            throw new EvaluatorException(ex.getMessage());
        }

        BigDecimal raw;
        try {
            raw = ParseSupport.parseScore(answer);
        } catch (IllegalArgumentException ex) {
            throw new EvaluatorException(ex.getMessage());
        }
        BigDecimal[] range = ScoreRanges.of(config, BigDecimal.ZERO, BigDecimal.valueOf(100));
        BigDecimal clamped = raw.max(range[0]).min(range[1]);
        return new Result(clamped, ParseSupport.parseReason(answer));
    }

    /** 占位符替换；expected 为空时按约定替换成空串（接口文档 §八 ⑧） */
    private String fill(String template, String input, String expected, String actual) {
        return template
                .replace("{{input}}", input == null ? "" : input)
                .replace("{{expectedOutput}}", expected == null ? "" : expected)
                .replace("{{actualOutput}}", actual == null ? "" : actual);
    }

    private String str(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    public record Result(BigDecimal score, String reason) {
    }

    /** 模型评估失败；调用方记成该评估结果的 failed */
    public static class EvaluatorException extends RuntimeException {
        public EvaluatorException(String message) {
            super(message);
        }
    }
}
