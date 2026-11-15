package com.minicoze.server.conversation.vo;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 单条消息的 token 明细。
 *
 * 来源是 {@code message.token_usage}（JSONB 列，实体里是 JSON 字符串），
 * 由 {@code AgentRunSummary} 从 done 帧原样透传后写入。字段名跟 done 帧一致（camelCase），
 * 所以这里用 JsonNode 按同名取值，不再另建一套 DTO —— 两边字段各写一份迟早对不上。
 *
 * 这些值是**多轮累计**：一次对话可能调 3~4 次模型（每次工具返回后都要重发上下文），
 * 这里是各次调用的和。{@code totalTokens} 因此很容易大于 {@code max_tokens}，
 * 那是正常现象，不代表配置没生效、也不代表被截断。判断截断看 done 帧的 finishReason。
 *
 * 解析一律宽容：null、空串、非法 JSON、字段缺失都退化成合适的默认值或整体 null。
 * 理由和 SSE 的 parseDone 一致 —— 统计字段只用于展示，不该有否决一条历史消息的权力。
 */
@Schema(description = "单条消息的 token 明细（多轮累计值）")
public record TokenUsageVO(

        @Schema(description = "输入 token 合计（promptTokens）", example = "25219")
        Integer promptTokens,

        @Schema(description = "输出 token 合计（completionTokens），含思考", example = "2923")
        Integer completionTokens,

        @Schema(description = "其中思考消耗的 token（reasoningTokens）", example = "1322")
        Integer reasoningTokens,

        @Schema(description = "输入 + 输出合计", example = "28142")
        Integer totalTokens) {

    /** 与 SSE done 帧同名的解析器；只为容忍脏数据，不做业务校验。 */
    private static final ObjectMapper MAPPER = new ObjectMapper();

    /**
     * 解析 token_usage 列。
     *
     * @param raw JSONB 列读出的字符串，可能为 null
     * @return 解析结果；无法解析或全部字段缺失时返回 null（前端据此不渲染统计行）
     */
    public static TokenUsageVO parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        JsonNode node;
        try {
            node = MAPPER.readTree(raw);
        } catch (Exception ex) {
            // 脏数据不该让整个消息列表 500：这条消息的统计行不显示即可
            return null;
        }
        if (node == null || !node.isObject()) {
            return null;
        }
        Integer prompt = intOrNull(node, "promptTokens");
        Integer completion = intOrNull(node, "completionTokens");
        Integer reasoning = intOrNull(node, "reasoningTokens");
        Integer total = intOrNull(node, "totalTokens");
        if (prompt == null && completion == null && reasoning == null && total == null) {
            return null;
        }
        return new TokenUsageVO(prompt, completion, reasoning, total);
    }

    private static Integer intOrNull(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull() || !value.canConvertToInt()) {
            return null;
        }
        return value.intValue();
    }
}
