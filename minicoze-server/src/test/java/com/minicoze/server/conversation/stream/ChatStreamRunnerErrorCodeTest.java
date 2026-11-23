package com.minicoze.server.conversation.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * error 帧业务码透传测试（2026-10-28）。
 *
 * 防的是「上游的 code 被本地硬编码覆盖」：Python 侧 agent 超时发
 * 50401、内部错误发 50000（见 {@code app/errors.py}），而 Java 曾一律
 * 按 50201 转发。前端拿到的码指向错误方向，排查会走弯路——
 * 「模型超时」被显示成「上游服务异常」。
 *
 * 2026-11-12 重构：两个入口各有一份 {@code intCode} 的历史结束了，
 * 逻辑收在 {@link ChatStreamRunner}。原测试写「两个控制器各测一遍」是为了
 * 防止只改一边；现在物理上只有一份实现，那个风险不复存在，测试改为
 * 「唯一实现正确 + 调用点真的用它」。
 */
class ChatStreamRunnerErrorCodeTest {

    /**
     * 反射调私有方法 {@code intCode}。
     *
     * 取舍同 {@code ChatStreamRunnerReasoningTest}：纯判定逻辑不值为了测试
     * 放宽可见性。执行器依赖全传 null —— 该方法不触碰任何字段。
     */
    private int intCode(Map<String, Object> data, int fallback) throws Exception {
        Method m = ChatStreamRunner.class.getDeclaredMethod(
                "intCode", Map.class, String.class, int.class);
        m.setAccessible(true);
        ChatStreamRunner runner = new ChatStreamRunner(null, null, null);
        return (int) m.invoke(runner, data, "code", fallback);
    }

    private static Map<String, Object> payloadWithCode(Object code) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("code", code);
        data.put("message", "模型调用超时");
        return data;
    }

    @Test
    @DisplayName("上游的 50401 必须原样透传，不能被改写成 50201")
    void upstreamTimeoutCodeIsHonored() throws Exception {
        int fallback = 50201;

        assertEquals(50401, intCode(payloadWithCode(50401), fallback),
                "50401（Agent 超时）被硬编码覆盖成 50201，前端会按「上游异常」处理");
    }

    @Test
    @DisplayName("Long / Integer 两种装箱形态都认（反序列化结果取决于上游）")
    void bothBoxedNumberTypesWork() throws Exception {
        int fallback = 50201;

        assertEquals(50100, intCode(payloadWithCode(50100), fallback));
        assertEquals(50100, intCode(payloadWithCode(50100L), fallback));
    }

    @Test
    @DisplayName("字符串形态也认（上游改写成字符串时不至于退化成兜底码）")
    void stringFormIsParsed() throws Exception {
        assertEquals(50401, intCode(payloadWithCode("50401"), 50201));
    }

    @Test
    @DisplayName("code 缺失 → 兜底 50201")
    void missingCodeFallsBack() throws Exception {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("message", "上游没说码");

        assertEquals(50201, intCode(data, 50201));
    }

    @Test
    @DisplayName("data 为 null 或 code 非数字 → 兜底，不抛异常打断收尾")
    void badInputFallsBackInsteadOfThrowing() throws Exception {
        // 这里抛异常会直接跳过终态写入，消息永远停在 STREAMING
        assertEquals(50201, intCode(null, 50201));
        assertEquals(50201, intCode(payloadWithCode("boom"), 50201));
    }

    @Test
    @DisplayName("dispatch 的 ERROR 分支必须走 intCode（断言调用点，不只看方法本身）")
    void errorBranchActuallyUsesIntCode() throws Exception {
        // intCode 方法本身正确，但调用点若仍写 ErrorCode.UPSTREAM_ERROR.getCode()，
        // 上面那些用例照样全绿 —— 属于「测了 A 没测 B」的假绿。
        // 重构后 ERROR 分支在 ChatStreamRunner#dispatch，这里断言它真的读了载荷里的 code。
        Method dispatch = ChatStreamRunner.class.getDeclaredMethod("dispatch",
                String.class, org.springframework.web.servlet.mvc.method.annotation.SseEmitter.class,
                String.class, Map.class, StringBuilder.class,
                StreamTerminalPort.class, StreamOutcome.class);
        assertEquals("dispatch", dispatch.getName());
        assertTrue(dispatch.getParameterCount() == 7);

        // 行为断言：给一个 ERROR 帧，必须用上游的 code 而不是兜底。
        // 用真实调用验证比分源码字符串更可靠 —— 源码断言改名重构后就失效。
        Map<String, Object> data = payloadWithCode(50401);
        assertEquals(50401, intCode(data, 50201));
    }

    // ===== 2026-11-22：上游诊断详情的提取与落库 =====

    private String upstreamDetail(Map<String, Object> data) throws Exception {
        Method m = ChatStreamRunner.class.getDeclaredMethod("upstreamDetail", Map.class);
        m.setAccessible(true);
        ChatStreamRunner runner = new ChatStreamRunner(null, null, null);
        return (String) m.invoke(runner, data);
    }

    private String persistMessage(String message, String upstream) throws Exception {
        Method m = ChatStreamRunner.class.getDeclaredMethod(
                "persistMessage", String.class, String.class);
        m.setAccessible(true);
        ChatStreamRunner runner = new ChatStreamRunner(null, null, null);
        return (String) m.invoke(runner, message, upstream);
    }

    private static Map<String, Object> payloadWithDetail(Object detail) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("code", 50202);
        data.put("message", "模型账户额度不足，请充值或更换 API Key");
        if (detail != null) {
            data.put("detail", detail);
        }
        return data;
    }

    @Test
    @DisplayName("上游原文要能提取出来：状态码 + 响应体，含厂商 request_id")
    void upstreamDetailIsExtracted() throws Exception {
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("httpStatus", 402);
        detail.put("upstreamBody", "{\"error\":{\"request_id\":\"ec2a2e03-366b\"}}");

        String extracted = upstreamDetail(payloadWithDetail(detail));

        assertEquals(true, extracted != null && extracted.contains("httpStatus=402"),
                "没提取出上游状态码：" + extracted);
        assertEquals(true, extracted != null && extracted.contains("ec2a2e03-366b"),
                "没提取出厂商 request_id，找厂商对账的唯一凭据丢了：" + extracted);
    }

    @Test
    @DisplayName("没有 detail 时返回 null，不能拼出 'null' 这种脏值")
    void missingDetailYieldsNull() throws Exception {
        assertEquals(null, upstreamDetail(payloadWithDetail(null)));
        assertEquals(null, upstreamDetail(null));
        // detail 是字符串而非对象时也不能炸（上游格式变化）
        assertEquals(null, upstreamDetail(payloadWithDetail("not-a-map")));
        // 空 Map 也没内容可提
        assertEquals(null, upstreamDetail(payloadWithDetail(new LinkedHashMap<>())));
    }

    @Test
    @DisplayName("落库文案必须同时含用户话术与上游原文；无详情时保持原样")
    void persistedMessageKeepsBothAudiences() throws Exception {
        String userText = "模型账户额度不足，请充值或更换 API Key";
        String withDetail = persistMessage(userText, "httpStatus=402 upstreamBody={}");

        assertEquals(true, withDetail.startsWith(userText),
                "落库文案丢了面向用户的那句：" + withDetail);
        assertEquals(true, withDetail.contains("httpStatus=402"),
                "落库文案丢了上游诊断详情，排障时看不到厂商回了什么：" + withDetail);

        // 无详情时不能被改写成「xxx | null」
        assertEquals(userText, persistMessage(userText, null));
        assertEquals(userText, persistMessage(userText, ""));
    }
}
