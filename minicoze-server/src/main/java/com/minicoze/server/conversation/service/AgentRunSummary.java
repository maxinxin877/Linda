package com.minicoze.server.conversation.service;

import java.util.Map;

/**
 * 一次执行的汇总结果（来自 done 帧）。
 *
 * 刻意不建 20 个字段的 record：核心 E 只关心落库所需的几个，其余（如每个 tool 的耗时）
 * 由各自模块的表负责，不在本表重复存。
 *
 * @param tokenUsage token 明细（JSON 字符串，直接存 message.token_usage）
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
        Integer referenceCount) {

    /** 空汇总（异常路径下用） */
    public static AgentRunSummary empty() {
        return new AgentRunSummary(null, null, null, null, null, 0, 0, 0, 0, 0, 0, 0);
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
                integer(done.get("referenceCount")));
    }

    private static String str(Object v) {
        return v == null ? null : String.valueOf(v);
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
