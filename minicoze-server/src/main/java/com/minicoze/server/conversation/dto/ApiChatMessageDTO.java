package com.minicoze.server.conversation.dto;

import jakarta.validation.constraints.NotBlank;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 外部链路单条消息。
 *
 * role 取 user / assistant / system，大小写不敏感（Python 侧转小写给 OpenAI）。
 *
 * system 可以传，但 E 侧会把它抽出来合并进 systemPrompt，不会原样透传：Python
 * {@code _build_messages()} 先按 systemPrompt 追加一条 system 再遍历 messages，
 * 若原样带上模型会收到两条，部分端点直接 400。
 */
@Schema(description = "单条对话消息")
public record ApiChatMessageDTO(

        @NotBlank(message = "messages[].role 不能为空")
        @Schema(description = "角色：user / assistant / system，大小写不敏感",
                requiredMode = Schema.RequiredMode.REQUIRED, example = "user",
                allowableValues = {"user", "assistant", "system"})
        String role,

        @NotBlank(message = "messages[].content 不能为空")
        @Schema(description = "消息正文", requiredMode = Schema.RequiredMode.REQUIRED,
                example = "帮我总结一下这段代码的作用")
        String content) {
}