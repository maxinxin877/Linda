package com.minicoze.server.knowledge.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;

/** 2.6 知识库启用/停用入参。 */
@Schema(description = "知识库启用/停用入参")
public record UpdateKbStatusDTO(
        @Schema(description = "目标状态：ACTIVE（启用）/ DISABLED（停用）", example = "DISABLED")
        @NotBlank String status) {
}
