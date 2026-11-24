package com.minicoze.server.conversation.vo;

import com.minicoze.server.common.constant.LocalTimeUtils;
import com.minicoze.server.conversation.entity.MessageEntity;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 单条消息出参。
 *
 * id / conversationId 出参是字符串——JacksonConfig 全局转换防 JS 精度丢失。
 * createdAt 也是字符串（带 +08:00 偏移），不是毫秒时间戳。
 */
@Schema(description = "单条历史消息")
public record MessageVO(

        @Schema(description = "消息 id（出参是字符串，防 JS 精度丢失）", example = "1900000000000003001")
        Long id,

        @Schema(description = "所属会话 id", example = "1900000000000001001")
        Long conversationId,

        @Schema(description = "这条消息所属链路的 id（32 位小写 hex），可用于查 /traces/{traceId} 看执行明细")
        String traceId,

        @Schema(description = "角色。一律【大写】：USER（用户）/ ASSISTANT（助手），"
                + "另有 SYSTEM / TOOL（DB CHECK 约束见 V1.4）。"
                + "此前误写成小写 user/assistant，前端按 Swagger 写 role === \"user\" 恒为 false",
                allowableValues = {"USER", "ASSISTANT", "SYSTEM", "TOOL"},
                example = "USER")
        String role,

        @Schema(description = "消息正文。assistant 消息只存最终答案，思维链不入库", example = "帮我总结一下这段代码的作用")
        String content,

        @Schema(description = "本轮使用的模型名；user 消息为 null", example = "qwen3-max")
        String model,

        @Schema(description = "会话内序号，从 1 开始单调递增。排序必须按 seq，不能按 createdAt："
                + "PG TIMESTAMP 撞时钟分辨率，一次发送的多行 created_at 极易相同", example = "3")
        Integer seq,

        @Schema(description = "消息状态：STREAMING（生成中）/ COMPLETED（正常结束）/ FAILED（失败）/ "
                + "ABORTED（用户中断）。SUCCEEDED 是 agent_trace 的状态、不是 message 的，"
                + "两表取值域不同（DB CHECK 约束见 V1.4），别混用",
                allowableValues = {"STREAMING", "COMPLETED", "FAILED", "ABORTED"}, example = "COMPLETED")
        String status,

        @Schema(description = "创建时间，ISO-8601 带 +08:00 偏移（字符串，不是毫秒时间戳）",
                example = "2026-10-28T14:30:05+08:00")
        String createdAt,

        @Schema(description = "本轮总耗时（整数毫秒）。user 消息为 null", example = "2431")
        Integer latencyMs,

        @Schema(description = "首 token 耗时（整数毫秒，Time To First Token）。user 消息或未产出 token 时为 null",
                example = "412")
        Integer ttftMs,

        @Schema(description = "失败原因。仅 status=FAILED 时有值，成功时为 null")
        String errorMessage,

        @Schema(description = "本轮 token 明细。user 消息或历史数据缺失时为 null。"
                + "全是**多轮累计值**（llm_call_count 次模型调用之和），不是单次调用的用量，"
                + "所以 totalTokens 超过 max_tokens 属正常，别拿它判断截断")
        TokenUsageVO tokenUsage,

        @Schema(description = "本轮附件。无附件时是空数组（不是 null），"
                + "前端可无条件遍历。历史版本没这个字段时同样会得到 null，两侧都要容忍")
        List<MessageAttachmentVO> attachments) {

    /** 无附件场景的便捷构造（保持既有调用点不变）。 */
    public static MessageVO from(MessageEntity e) {
        return from(e, List.of());
    }

    public static MessageVO from(MessageEntity e, List<MessageAttachmentVO> attachments) {
        return new MessageVO(
                e.getId(),
                e.getConversationId(),
                e.getTraceId(),
                e.getRole(),
                e.getContent(),
                e.getModel(),
                e.getSeq(),
                e.getStatus(),
                LocalTimeUtils.format(e.getCreatedAt()),
                e.getLatencyMs(),
                e.getTtftMs(),
                e.getErrorMessage(),
                TokenUsageVO.parse(e.getTokenUsage()),
                attachments == null ? List.of() : attachments);
    }
}