package com.minicoze.server.modelmanagement.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/** 启用 / 停用入参 */
public record ModelStatusUpdateDTO(

        @Schema(description = "目标状态：active 启用 / disabled 停用", example = "disabled",
                requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "status 不能为空")
        @Pattern(regexp = "^(active|disabled)$", message = "status 只能是 active 或 disabled")
        String status) {
}
