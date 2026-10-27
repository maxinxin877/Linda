package com.minicoze.server.conversation.dto;

import jakarta.validation.constraints.NotBlank;

/**
 * 外部链路单条消息。
 *
 * <p>role 取 user / assistant / system，大小写不敏感（Python 侧转小写给 OpenAI）。
 *
 * <p>🔴 system 可以传，但 E 侧会把它抽出来合并进 systemPrompt，不会原样透传：Python
 * {@code _build_messages()} 先按 systemPrompt 追加一条 system 再遍历 messages，
 * 若原样带上模型会收到两条，部分端点直接 400。
 */
public record ApiChatMessageDTO(

        @NotBlank(message = "messages[].role 不能为空")
        String role,

        @NotBlank(message = "messages[].content 不能为空")
        String content) {
}