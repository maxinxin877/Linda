package com.minicoze.server.modelmanagement.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** 重置 API Key 入参 */
public record ApiKeyResetDTO(

        @Schema(description = "新明文 API Key，长度 8~512，字符集 A-Za-z0-9._-",
                example = "sk-zzzzzzzzzzzzzzzzzzzz", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "apiKey 不能为空")
        @Size(min = 8, max = 512, message = "apiKey 长度须为 8~512")
        @Pattern(regexp = "^[A-Za-z0-9._-]+$", message = "apiKey 只能包含字母、数字、下划线、连字符、小数点")
        String apiKey) {
}
