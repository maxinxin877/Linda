package com.minicoze.server.knowledge.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import java.math.BigDecimal;

/** 挂库单条（PUT items 元素 / POST 增量 body）。 */
@Schema(description = "挂库单条")
public record BindingItemDTO(
        @Schema(description = "知识库 ID（字符串雪花）", example = "1900000000000000001")
        @NotBlank String knowledgeBaseId,

        @Schema(description = "是否启用，缺省 true", example = "true")
        Boolean enabled,

        @Schema(description = "该库检索 topK（1~20），一期恒 null", example = "5")
        @Min(1) @Max(20) Integer topK,

        @Schema(description = "该库最小相似度（0~1），一期恒 null", example = "0.35")
        @DecimalMin("0") @DecimalMax("1") BigDecimal scoreThreshold) {
}