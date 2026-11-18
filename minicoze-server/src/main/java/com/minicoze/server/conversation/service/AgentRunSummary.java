package com.minicoze.server.conversation.service;

import java.util.Map;

/**
 * 一次执行的汇总结果（来自 done 帧）。
 *
 * 刻意不建 20 个字段的 record：核心 E 只关心落库所需的几个，其余（如每个 tool 的耗时）
 * 由各自模块的表负责，不在本表重复存。
 *
 * @param tokenUsage token 明细（JSON 字符串，直接存 message.token_usage）
 * @param reasoningTokens 思考 token 数（推理模型）。
 *        与 completionTokens 分开记，因为推理模型把思考也算进输出预算，
 *        「正文没出来但 completionTokens 满了」只有拆开才看得懂。
 * @param finishReason 结束原因：stop / length / tool_limit 等。
 *        length 表示被 max_tokens 截断，链路页据此提示「内容不完整」。
 * @param emptyBody 本轮正文是否为空（Python 侧的 emptyBody）。
 *        推理模型把思考也算进输出预算，思考吃满时正文一个 token 都没有，
 *        表现为用户看到一个空气泡。仅凭 finishReason=length 判断不出来：
 *        截断但已有部分正文时同样成立，两者给用户的提示完全不同。
 * @param firstReasoningMs 首个**任意** token（含思维链）的毫秒数。
 *        与 {@code ttftMs} 并列而非替代：{@code ttftMs} 是「答案开始输出」，
 *        这一项是「屏幕上有反应」。用户感知的是后者（见 docs/74 第三章）。
 *        推理模型思考 10s 才出答案时两者差 10s，只看 ttftMs 会把它当成真的卡了。
 * @param noToken 本轮是否**一个 token 都没产出**。
 *        两个时间字段在无 token 时会兜底成 durationMs，导致
 *        {@code firstTokenMs == durationMs} 无法区分「单 token 回答」与「压根没出内容」。
 *        后者是质量问题，必须能被单独识别（见 docs/75 问题四）。
 */
public record AgentRunSummary(
        String modelName,
        Long modelId,
        String tokenUsage,
        Integer durationMs,
        Integer ttftMs,
        Integer promptTokens,
        Integer completionTokens,
        Integer totalTokens,
        Integer llmCallCount,
        Integer toolCallCount,
        Integer toolFailedCount,
        Integer referenceCount,
        Integer reasoningTokens,
        String finishReason,
        boolean emptyBody,
        Integer firstReasoningMs,
        boolean noToken) {

    /** 空汇总（异常路径下用） */
    public static AgentRunSummary empty() {
        return new AgentRunSummary(null, null, null, null, null, 0, 0, 0, 0, 0, 0, 0, 0, null, false,
                null, false);
    }

    /**
     * 是否因输出上限被截断。
     *
     * 单独给个判定方法而不是让各处写 equals("length")：拼写错了不报错，
     * 只会让「被截断却显示正常」悄悄回来。
     */
    public boolean truncated() {
        return "length".equalsIgnoreCase(finishReason);
    }

    /** 从 done 帧载荷提取；缺字段一律按 0/null 处理，不抛异常 */
    @SuppressWarnings("unchecked")
    public static AgentRunSummary from(Map<String, Object> done) {
        if (done == null) {
            return empty();
        }
        return new AgentRunSummary(
                str(done.get("model")),
                lng(done.get("modelId")),
                str(done.get("tokenUsage")),
                integer(done.get("durationMs")),
                integer(done.get("ttftMs")),
                integer(done.get("promptTokens")),
                integer(done.get("completionTokens")),
                integer(done.get("totalTokens")),
                integer(done.get("llmCallCount")),
                integer(done.get("toolCallCount")),
                // 工具失败次数：与 toolCallCount 分开，否则「调用 3 次全失败」
                // 与「调用 3 次全成功」在链路上无法区分
                integer(done.get("toolFailedCount")),
                integer(done.get("referenceCount")),
                integer(done.get("reasoningTokens")),
                str(done.get("finishReason")),
                // Python 侧显式标记「正文为空」。不能用 finishReason=length 代替：
                // 截断但已产出部分正文时同样成立，两种情形给用户的提示不同。
                bool(done.get("emptyBody")),
                // 首个任意 token（含思维链）。老版本 Python 不下发该字段时落 null，
                // 不能拿 ttftMs 顶替 —— 那是伪造数据，会把两类指标混为一谈。
                integer(done.get("firstReasoningMs")),
                // 无 token 标记：两个时间字段都会兜底成 durationMs，
                // 这个布尔是唯一能区分「单 token 回答」与「没有内容」的信号。
                // 老版本 Python 不下发 → false（不冤枉正常回答）
                bool(done.get("noToken")));
    }

    private static String str(Object v) {
        return v == null ? null : String.valueOf(v);
    }

    /**
     * 宽松取布尔：Python 可能给 true/false，也可能给字符串 "true"。
     * 缺失或无法识别一律按 false —— 老版本 Python 不下发该字段时，
     * 不能因此把正常回答误标成「空正文」。
     */
    private static boolean bool(Object v) {
        if (v == null) {
            return false;
        }
        if (v instanceof Boolean b) {
            return b;
        }
        return Boolean.parseBoolean(String.valueOf(v));
    }

    private static Long lng(Object v) {
        if (v == null) {
            return null;
        }
        try {
            return Long.parseLong(String.valueOf(v));
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    /**
     * 宽松取整数：Python 侧可能给字符串或数字，直接强转会 ClassCastException。
     * 不能抛异常——done 帧的统计字段缺失不该让整个对话失败。
     */
    private static Integer integer(Object v) {
        if (v == null) {
            return null;
        }
        if (v instanceof Number n) {
            return n.intValue();
        }
        try {
            return Integer.parseInt(String.valueOf(v));
        } catch (NumberFormatException ex) {
            return null;
        }
    }
}
