package com.minicoze.server.conversation.stream;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 推理模型标记位识别测试（2026-10-23）。
 *
 * 为什么重要：推理模型（DeepSeek-V4-Pro）的思考过程走
 * {@code reasoning_content}，与正式答案 {@code content} 是两个字段。
 * Java 侧若把思考过程也累加进 {@code message.content}，
 * 用户刷新后看到的就是「思考过程 + 答案」的拼接体。
 *
 * 7 类事件是冻结契约，思维链不新增第 8 类事件，
 * 靠 token 帧上的 {@code reasoning} 标记位区分。
 *
 * 2026-11-12 重构：判定逻辑从两个控制器收敛到 {@link ChatStreamRunner}。
 */
class ChatStreamRunnerReasoningTest {

    /**
     * 调用被测的私有方法。
     *
     * {@code isReasoning} 是 private：纯判定逻辑不值为了测试放宽可见性。
     * 执行器依赖全传 null —— 该方法不触碰任何字段。
     */
    private boolean isReasoning(Map<String, Object> data) throws Exception {
        Method m = ChatStreamRunner.class.getDeclaredMethod("isReasoning", Map.class);
        m.setAccessible(true);
        ChatStreamRunner runner = new ChatStreamRunner(null, null, null);
        return (Boolean) m.invoke(runner, data);
    }

    @Test
    @DisplayName("🔴 reasoning=true 的 token 帧是思考过程")
    void trueMarkIsReasoning() throws Exception {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("text", "让我想想");
        data.put("reasoning", Boolean.TRUE);

        assertTrue(isReasoning(data));
    }

    @Test
    @DisplayName("🔴 普通 token 帧（无 reasoning 键）不是思考过程")
    void absentMarkIsNotReasoning() throws Exception {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("text", "正式答案");

        assertFalse(isReasoning(data));
    }

    @Test
    @DisplayName("🔴 reasoning=false 不是思考过程")
    void falseMarkIsNotReasoning() throws Exception {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("text", "正式答案");
        data.put("reasoning", Boolean.FALSE);

        assertFalse(isReasoning(data));
    }

    @Test
    @DisplayName("🔴 字符串形态的标记也能识别（JSON 反序列化的类型不确定）")
    void stringMarkIsReasoning() throws Exception {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("text", "让我想想");
        data.put("reasoning", "true");

        assertTrue(isReasoning(data));
    }

    @Test
    @DisplayName("🔴 data 为 null 不炸")
    void nullDataIsSafe() throws Exception {
        assertFalse(isReasoning(null));
    }
}
