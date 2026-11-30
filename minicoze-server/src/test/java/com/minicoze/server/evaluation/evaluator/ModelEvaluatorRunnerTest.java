package com.minicoze.server.evaluation.evaluator;

import com.minicoze.server.evaluation.support.EvalChatClient;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 模型评估器的单测。
 *
 * <p>重点锁两件事：
 * <ul>
 *   <li>占位符必须被替换 —— 没替换的话模型看到的是字面量 {@code {{actualOutput}}}，
 *       它会一本正经地给一个与回答无关的分</li>
 *   <li>越界分数要裁剪 —— 模型偶尔给 105 或 -5，这与「评估器坏了」不是一回事</li>
 * </ul>
 */
class ModelEvaluatorRunnerTest {

    private static final String MODEL_ID = "2119381890569338881";

    private Map<String, Object> config(String prompt) {
        Map<String, Object> config = new HashMap<>();
        config.put("modelId", MODEL_ID);
        config.put("prompt", prompt);
        return config;
    }

    @Test
    @DisplayName("三个占位符都被替换成实际内容")
    void fillsAllPlaceholders() {
        EvalChatClient client = mock(EvalChatClient.class);
        when(client.complete(eq(MODEL_ID), anyString()))
                .thenReturn("{\"score\": 80, \"reason\": \"还行\"}");

        ModelEvaluatorRunner runner = new ModelEvaluatorRunner(client);
        runner.evaluate(config("输入={{input}} 预期={{expectedOutput}} 实际={{actualOutput}}"),
                "签收后能退吗", "7 日内可退", "7 日内可无理由退货");

        ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
        verify(client).complete(eq(MODEL_ID), captor.capture());
        String sent = captor.getValue();
        assertTrue(sent.contains("签收后能退吗"));
        assertTrue(sent.contains("7 日内可退"));
        assertTrue(sent.contains("7 日内可无理由退货"));
        // 占位符本身不该残留
        assertTrue(!sent.contains("{{"));
    }

    @Test
    @DisplayName("条目没有预期输出时，占位符替换成空串而不是 null")
    void nullExpectedBecomesEmpty() {
        EvalChatClient client = mock(EvalChatClient.class);
        when(client.complete(eq(MODEL_ID), anyString()))
                .thenReturn("{\"score\": 60, \"reason\": \"一般\"}");

        ModelEvaluatorRunner runner = new ModelEvaluatorRunner(client);
        runner.evaluate(config("预期=[{{expectedOutput}}] 实际={{actualOutput}}"),
                "问", null, "答");

        ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
        verify(client).complete(eq(MODEL_ID), captor.capture());
        assertTrue(captor.getValue().contains("预期=[]"));
    }

    @Test
    @DisplayName("模型给出超过上限的分数时裁剪到上限")
    void clampsAboveMax() {
        EvalChatClient client = mock(EvalChatClient.class);
        when(client.complete(eq(MODEL_ID), anyString()))
                .thenReturn("{\"score\": 105, \"reason\": \"太好了\"}");

        ModelEvaluatorRunner.Result result = new ModelEvaluatorRunner(client)
                .evaluate(config("评 {{actualOutput}}"), "问", "预", "答");
        assertEquals(0, result.score().compareTo(BigDecimal.valueOf(100)));
    }

    @Test
    @DisplayName("模型给出负分时裁剪到下限")
    void clampsBelowMin() {
        EvalChatClient client = mock(EvalChatClient.class);
        when(client.complete(eq(MODEL_ID), anyString()))
                .thenReturn("{\"score\": -5, \"reason\": \"完全不对\"}");

        ModelEvaluatorRunner.Result result = new ModelEvaluatorRunner(client)
                .evaluate(config("评 {{actualOutput}}"), "问", "预", "答");
        assertEquals(0, result.score().compareTo(BigDecimal.ZERO));
    }

    @Test
    @DisplayName("模型调用失败时抛 EvaluatorException，由上层记成该评估结果 failed")
    void chatFailurePropagates() {
        EvalChatClient client = mock(EvalChatClient.class);
        when(client.complete(eq(MODEL_ID), anyString()))
                .thenThrow(new EvalChatClient.EvalChatException("上游 500"));

        assertThrows(ModelEvaluatorRunner.EvaluatorException.class,
                () -> new ModelEvaluatorRunner(client)
                        .evaluate(config("评 {{actualOutput}}"), "问", "预", "答"));
    }

    @Test
    @DisplayName("模型输出里没有数字时抛 EvaluatorException")
    void unparsableScoreFails() {
        EvalChatClient client = mock(EvalChatClient.class);
        when(client.complete(eq(MODEL_ID), anyString()))
                .thenReturn("合格");

        assertThrows(ModelEvaluatorRunner.EvaluatorException.class,
                () -> new ModelEvaluatorRunner(client)
                        .evaluate(config("评 {{actualOutput}}"), "问", "预", "答"));
    }

    @Test
    @DisplayName("缺 modelId 时不发请求直接失败")
    void missingModelId() {
        EvalChatClient client = mock(EvalChatClient.class);
        Map<String, Object> config = new HashMap<>();
        config.put("prompt", "评 {{actualOutput}}");

        assertThrows(ModelEvaluatorRunner.EvaluatorException.class,
                () -> new ModelEvaluatorRunner(client).evaluate(config, "问", "预", "答"));
    }
}
