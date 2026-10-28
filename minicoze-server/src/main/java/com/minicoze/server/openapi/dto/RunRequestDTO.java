package com.minicoze.server.openapi.dto;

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
        @Size(max = 100, message = "messages 最多 100 条")
        @Valid
        List<MessageDTO> messages,

        /** 同步接口恒 false，可省略；流式恒 true */
        Boolean stream,

        /** 覆盖 AgentConfig；本期 Mock 不消费 */
        Float temperature,

        /** 覆盖 AgentConfig；本期 Mock 不消费 */
        Integer maxTokens
) {
}
