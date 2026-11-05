package com.minicoze.server.openapi.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * /run 与 /stream 的公共请求体，见接口文档 §2.1。
 *
 * <p>❌ 已删除的字段不要再加回来：tools / knowledgeBaseIds（一期以 AgentConfig 为准），
 * user（userId 从 API Key 反查，不信任请求体）。
 *
 * <p>temperature / maxTokens 本期 Mock 不消费，仅接收并留给真实实现。
 */
public record RunRequestDTO(
        @NotEmpty(message = "messages 不能为空")
        @Size(max = 50, message = "messages 最多 50 条（含 system）")
        @Valid
        List<MessageDTO> messages,

        /** 同步接口恒 false，可省略；流式恒 true */
        @Schema(description = "同步接口恒为 false，流式恒为 true；本期由端点决定，传值无效", example = "false")
        Boolean stream,

        /** 覆盖 AgentConfig；本期 Mock 不消费 */
        @Schema(description = "本期不生效，仅接收。覆盖 Agent 配置用", example = "0.7")
        Float temperature,

        /** 覆盖 AgentConfig；本期 Mock 不消费 */
        @Schema(description = "本期不生效，仅接收", example = "2048")
        Integer maxTokens
) {
}
