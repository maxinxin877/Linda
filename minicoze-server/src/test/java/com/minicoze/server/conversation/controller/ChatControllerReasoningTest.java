package com.minicoze.server.conversation.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
 * <p>🔴 <b>为什么重要</b>：推理模型（DeepSeek-V4-Pro）的思考过程走
 * {@code reasoning_content}，与正式答案 {@code content} 是两个字段。
 * Java 侧若把思考过程也累加进 {@code message.content}，
 * 用户刷新后看到的就是「思考过程 + 答案」的拼接体。
 *
 * <p>7 类事件是冻结契约，思维链不新增第 8 类事件，
 * 靠 token 帧上的 {@code reasoning} 标记位区分。
 */
class ChatControllerReasoningTest {

    /**
     * 调用被测的私有方法。
     *
     * <p>🔴 {@code isReasoning} 是 private：它是 Controller 内部的纯判定逻辑，
     * 不值得为测试放宽可见性（改成 protected/package-private 反而扩大了 API 面）。
     * 反射调用在这里是权衡后的选择。
     *
     * <p>实例也走反射拿：{@code ChatController} 的构造器要 6 个依赖，
     * 造一个全是 null 的实例不现实（虽然本方法不碰依赖），
     * 用 {@code Unsafe} 之外的干净办法是反射调无参构造 —— 但它没有无参构造。
     * 所以直接用构造器反射传 null，方法本身不依赖任何字段。
     */
    private boolean isReasoning(Map<String, Object> data) throws Exception {
        Method m = ChatController.class.getDeclaredMethod("isReasoning", Map.class);
        m.setAccessible(true);
        Class<?>[] paramTypes = m.getParameterTypes();
        assertEquals(1, paramTypes.length);
        Object controller = newChatController();
        return (Boolean) m.invoke(controller, data);
    }

    /** 造一个 ChatController 实例（依赖全 null，方法本身不碰它们） */
    private Object newChatController() throws Exception {
        java.lang.reflect.Constructor<?> ctor = ChatController.class.getDeclaredConstructors()[0];
        ctor.setAccessible(true);
        Object[] args = new Object[ctor.getParameterCount()];
        return ctor.newInstance(args);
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
