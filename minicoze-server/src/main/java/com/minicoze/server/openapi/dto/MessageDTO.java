package com.minicoze.server.openapi.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/**
 * 一条对话消息，见接口文档 §2.1。
 *
 * <p>role 仅三种：system / user / assistant。核心 E 的 message 表只有
 * USER / ASSISTANT，system 由核心 D 在透传前合并进 systemPrompt（本期 Mock 不涉及）。
 */
public record MessageDTO(
        @NotBlank
        @Pattern(regexp = "system|user|assistant", message = "role只能是system|user|assistant")
        String role,
        @NotBlank(message = "content不能为空")
        String content

) {

}
