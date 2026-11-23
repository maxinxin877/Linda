package com.minicoze.server.evaluation.dto;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.Map;

/**
 * 改评估器请求体，PATCH 语义：不传的字段保持原值。
 *
 * <p>改 {@code type} 时 {@code config} 必须一起传 —— 两种类型的 config 结构不兼容，
 * 只改 type 会把旧结构塞给新类型。这条约束在 service 里校验。
 */
public record UpdateEvaluatorDTO(
        @Size(max = 64, message = "名称最多 64 字符")
        String name,

        @Pattern(regexp = "model|code", message = "只能是 model 或 code")
        String type,

        @Size(max = 500, message = "说明最多 500 字符")
        String description,

        Map<String, Object> config
) {
}
