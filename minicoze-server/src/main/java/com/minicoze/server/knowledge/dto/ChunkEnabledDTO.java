package com.minicoze.server.knowledge.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

/**
 * 启用 / 禁用切片入参。
 *
 * <p>禁用的切片不参与检索召回（检索 SQL 已有 {@code c.enabled = TRUE} 过滤），
 * 但内容与向量都保留，随时可以重新启用。
 */
@Schema(description = "启用/禁用切片入参")
public record ChunkEnabledDTO(
        @Schema(description = "是否启用", example = "false")
        @NotNull(message = "enabled 不能为空")
        Boolean enabled) {
}
