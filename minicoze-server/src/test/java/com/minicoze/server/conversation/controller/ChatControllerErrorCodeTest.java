package com.minicoze.server.conversation.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.minicoze.server.common.ErrorCode;

/**
 * error 帧业务码透传测试（2026-10-28）。
 *
 * 防的是「上游的 code 被本地硬编码覆盖」：Python 侧 agent 超时发
 * 50401、内部错误发 50000（见 {@code app/errors.py}），而 Java 曾一律
 * 按 50201 转发。前端拿到的码指向错误方向，排查会走弯路——
 * 「模型超时」被显示成「上游服务异常」。
 *
 * 两个控制器（{@code ChatController} / {@code InternalApiChatController}）
 * 各有一份同名逻辑，两处都必须测：只测一处等于没测另一处。
 */
class ChatControllerErrorCodeTest {

    /**
     * 反射调私有方法 {@code intCode}。
     *
     * 与 {@code ChatControllerReasoningTest} 同样的取舍：纯判定逻辑不值
     * 为了测试放宽可见性。控制器依赖全传 null——该方法不触碰任何字段。
     */
    private int intCode(Class<?> controllerClass, Map<String, Object> data, int fallback)
            throws Exception {
        Method m = controllerClass.getDeclaredMethod("intCode", Map.class, String.class, int.class);
        m.setAccessible(true);
        java.lang.reflect.Constructor<?> ctor = controllerClass.getDeclaredConstructors()[0];
        ctor.setAccessible(true);
        Object controller = ctor.newInstance(new Object[ctor.getParameterCount()]);
        return (int) m.invoke(controller, data, "code", fallback);
    }

    private static Map<String, Object> payloadWithCode(Object code) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("code", code);
        data.put("message", "模型调用超时");
        return data;
    }

    @Test
    @DisplayName("🔴 上游的 50401 必须原样透传，不能被改写成 50201")
    void upstreamTimeoutCodeIsHonored() throws Exception {
        int fallback = ErrorCode.UPSTREAM_ERROR.getCode();

        assertEquals(ErrorCode.AGENT_TIMEOUT.getCode(),
                intCode(ChatController.class, payloadWithCode(50401), fallback),
                "50401（Agent 超时）被硬编码覆盖成 50201，前端会按「上游异常」处理");
    }

    @Test
    @DisplayName("🔴 内部链路的控制器也要透传（两个控制器各一份逻辑）")
    void internalControllerAlsoHonorsCode() throws Exception {
        int fallback = ErrorCode.UPSTREAM_ERROR.getCode();

        assertEquals(ErrorCode.AGENT_TIMEOUT.getCode(),
                intCode(InternalApiChatController.class, payloadWithCode(50401), fallback));
        assertEquals(50000,
                intCode(InternalApiChatController.class, payloadWithCode(50000), fallback));
    }

    @Test
    @DisplayName("Long / Integer 两种装箱形态都认（反序列化结果取决于上游）")
    void bothBoxedNumberTypesWork() throws Exception {
        int fallback = ErrorCode.UPSTREAM_ERROR.getCode();

        assertEquals(50100, intCode(ChatController.class, payloadWithCode(50100), fallback));
        assertEquals(50100, intCode(ChatController.class, payloadWithCode(50100L), fallback));
    }

    @Test
    @DisplayName("字符串形态也认（上游改写成字符串时不至于退化成兜底码）")
    void stringFormIsParsed() throws Exception {
        assertEquals(50401,
                intCode(ChatController.class, payloadWithCode("50401"),
                        ErrorCode.UPSTREAM_ERROR.getCode()));
    }

    @Test
    @DisplayName("🔴 两个控制器的 error 分支都必须调用 intCode（断言调用点，不只看方法本身）")
    void errorBranchActuallyUsesIntCode() throws Exception {
        // intCode 方法本身正确，但调用点若仍写 ErrorCode.UPSTREAM_ERROR.getCode()，
        // 上面那些用例照样全绿 —— 属于「测了 A 没测 B」的假绿。
        // 这里直接读源码断言调用点，杜绝回退。
        for (String cls : new String[] {"ChatController", "InternalApiChatController"}) {
            String source = Files.readString(
                    Path.of("src/main/java/com/minicoze/server/conversation/controller/"
                            + cls + ".java"), StandardCharsets.UTF_8);

            // 抓的是 case SseEventType.ERROR -> { ... } 这一段
            int from = source.indexOf("case SseEventType.ERROR");
            assertTrue(from > 0, cls + " 里找不到 ERROR 分支");
            int to = Math.min(source.indexOf("case SseEventType.", from + 10) < 0
                    ? source.length()
                    : source.indexOf("case SseEventType.", from + 10), source.length());
            String branch = source.substring(from, to);

            assertTrue(branch.contains("intCode("),
                    cls + " 的 error 分支没有调用 intCode，上游的 code 会被硬编码覆盖");
            assertTrue(branch.contains("\"code\""),
                    cls + " 的 error 分支没有读取载荷里的 code 字段");
        }
    }

    @Test
    @DisplayName("code 缺失 → 兜底 50201")
    void missingCodeFallsBack() throws Exception {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("message", "上游没说码");

        int fallback = ErrorCode.UPSTREAM_ERROR.getCode();
        assertEquals(fallback, intCode(ChatController.class, data, fallback));
    }

    @Test
    @DisplayName("data 为 null 或 code 非数字 → 兜底，不抛异常打断收尾")
    void badInputFallsBackInsteadOfThrowing() throws Exception {
        int fallback = ErrorCode.UPSTREAM_ERROR.getCode();

        // 🔴 这里抛异常会直接跳过终态写入，消息永远停在 STREAMING
        assertEquals(fallback, intCode(ChatController.class, null, fallback));
        assertEquals(fallback, intCode(ChatController.class, payloadWithCode("boom"), fallback));
    }
}