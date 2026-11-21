package com.minicoze.server.conversation.vo;

import com.minicoze.server.common.constant.LocalTimeUtils;
import com.minicoze.server.conversation.entity.AgentTraceEntity;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 链路明细出参。
 *
 * 对外查询必须带 {@code AND user_id = ?}：内部回调那条 SQL 刻意不带归属条件
 * （user_id 就是要查出来的），但对外接口若复用它，任何登录用户改一下 URL 里的 traceId
 * 就能看别人的链路详情。
 *
 * id 类字段用 Long（DB 是 BIGINT），出参仍是字符串——JacksonConfig 全局转换防 JS 精度丢失。
 * 耗时与 token 全是整数，不是字符串。
 */
@Schema(description = "链路（一次对话执行）的明细与耗时统计")
public record TraceVO(

        @Schema(description = "链路 id（32 位小写 hex）。传 X-Trace-Id 头可让服务端沿用该 id")
        String traceId,

        @Schema(description = "所属会话 id。外部 SDK 入口发起的链路不落会话表，此处为 null")
        Long conversationId,

        @Schema(description = "所属 Agent id", example = "1900000000000002001")
        Long agentId,

        @Schema(description = "发起人用户 id", example = "1900000000000000001")
        Long userId,

        @Schema(description = "父链路 id。工具/工作流内部再发起的链路会用 parentTraceId 挂回来，顶层对话为 null")
        String parentTraceId,

        @Schema(description = "链路来源：WEB_UI（浏览器对话）/ SDK_API（外部 SDK）。"
                + "取值见 TraceSource 常量类，不要按「WEB / API」猜——"
                + "此前文档写的就是 WEB/API/SUB，与实际写入值不符，按它做数据对账会查出 0 行",
                allowableValues = {"WEB_UI", "SDK_API"}, example = "WEB_UI")
        String traceSource,

        @Schema(description = "链路状态：RUNNING / SUCCEEDED / FAILED / ABORTED / TIMEOUT。"
                + "ABORTED 是用户主动中断，与 FAILED 刻意区分",
                allowableValues = {"RUNNING", "SUCCEEDED", "FAILED", "ABORTED", "TIMEOUT"}, example = "SUCCEEDED")
        String status,

        @Schema(description = "本轮用户原始输入（已按 4000 字上限截断）", example = "帮我总结一下这段代码的作用")
        String inputText,

        @Schema(description = "本轮使用的模型名", example = "qwen3-max")
        String modelName,

        @Schema(description = "输入 token 数", example = "1842")
        Integer promptTokens,

        @Schema(description = "输出 token 数。推理模型的思维链 token 也计入（占 max_tokens）", example = "356")
        Integer completionTokens,

        @Schema(description = "总 token 数 = promptTokens + completionTokens", example = "2198")
        Integer totalTokens,

        @Schema(description = "模型调用次数。多轮 ReAct 会大于 1", example = "2")
        Integer llmCallCount,

        @Schema(description = "工具调用次数。插件与工作流都计入", example = "1")
        Integer toolCallCount,

        @Schema(description = "工具失败次数。与 toolCallCount 分开统计，为 0 表示全部成功", example = "0")
        Integer toolFailedCount,

        @Schema(description = "知识库引用条数", example = "0")
        Integer referenceCount,

        @Schema(description = "思考 token 数（推理模型的 reasoning_tokens）。"
                + "与 completionTokens 分开记：推理模型把思考也算进输出预算，"
                + "「正文没出来但 completion 满了」只有拆开才看得懂", example = "1204")
        Integer reasoningTokens,

        @Schema(description = "结束原因：stop / length / tool_limit 等。"
                + "length 表示被 max_tokens 截断，正文可能不完整甚至为空。"
                + "历史数据为 null（当时未记录）",
                allowableValues = {"stop", "length", "tool_limit"}, example = "stop")
        String finishReason,

        @Schema(description = "首 token 耗时（整数毫秒）。未产出任何 token 时为 null。"
                + "注意语义是「第一个正文 token」，不含思维链——"
                + "推理模型思考 6 秒才出正文时这里会显示 6000，而用户其实早就在看思考过程。"
                + "判断「用户多久看到反应」应看 firstReasoningMs",
                example = "412")
        Integer firstTokenMs,

        @Schema(description = "首响应耗时（整数毫秒）：第一个任意 token（含思维链）的时间。"
                + "这是用户真正感知到的「屏幕开始有反应」。"
                + "非推理模型下与 firstTokenMs 相等；历史数据为 null（当时未记录）",
                example = "180")
        Integer firstReasoningMs,

        @Schema(description = "prepare 阶段耗时（整数毫秒）：请求线程内落库 + 持会话行锁的时间。"
                + "它在首字指标之前，两者相加才是用户从点击到看到反应的完整时长",
                example = "14")
        Integer prepareCostMs,

        @Schema(description = "上下文压缩耗时（整数毫秒）。0 表示本轮未触发压缩，"
                + "null 表示历史数据未测量——两者含义不同，不能混用",
                example = "0")
        Integer compressCostMs,

        @Schema(description = "链路总耗时（整数毫秒），从开始到写终态。RUNNING 状态时为 null", example = "2860")
        Integer durationMs,

        @Schema(description = "错误码（字符串形式，便于区分来源）。仅失败时有值，如 50401 / 50201")
        String errorCode,

        @Schema(description = "错误信息。仅失败时有值")
        String errorMessage,

        @Schema(description = "开始时间，ISO-8601 带 +08:00 偏移（字符串，不是毫秒时间戳）",
                example = "2026-10-28T14:30:05+08:00")
        String startedAt,

        @Schema(description = "结束时间，同 startedAt 格式。RUNNING 状态时为 null",
                example = "2026-10-28T14:30:08+08:00")
        String finishedAt) {

    public static TraceVO from(AgentTraceEntity e) {
        return new TraceVO(
                e.getTraceId(),
                e.getConversationId(),
                e.getAgentId(),
                e.getUserId(),
                e.getParentTraceId(),
                e.getTraceSource(),
                e.getStatus(),
                e.getInputText(),
                e.getModelName(),
                e.getPromptTokens(),
                e.getCompletionTokens(),
                e.getTotalTokens(),
                e.getLlmCallCount(),
                e.getToolCallCount(),
                e.getToolFailedCount(),
                e.getReferenceCount(),
                e.getReasoningTokens(),
                e.getFinishReason(),
                e.getFirstTokenMs(),
                e.getFirstReasoningMs(),
                e.getPrepareCostMs(),
                e.getCompressCostMs(),
                e.getDurationMs(),
                e.getErrorCode(),
                e.getErrorMessage(),
                LocalTimeUtils.format(e.getStartedAt()),
                LocalTimeUtils.format(e.getFinishedAt()));
    }
}