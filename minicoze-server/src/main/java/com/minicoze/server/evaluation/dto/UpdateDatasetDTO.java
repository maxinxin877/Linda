package com.minicoze.server.evaluation.dto;

import jakarta.validation.constraints.Size;

/**
 * 改评测集请求体，PATCH 语义：不传的字段保持原值。
 *
 * <p>{@code description} 传空串表示清空描述，传 null 表示不动 —— 两者语义不同，
 * service 里据此区分，不要用 {@code StringUtils.hasText} 一并当成「没传」。
 */
public record UpdateDatasetDTO(
        @Size(max = 64, message = "名称最多 64 字符")
        String name,

        @Size(max = 500, message = "描述最多 500 字符")
        String description
) {
}
