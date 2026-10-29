package com.minicoze.server.agent.dto;

import java.math.BigDecimal;
import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

@Schema(description = "全量保存 Agent 知识库绑定请求")
public record SaveKnowledgeBindingsRequestDTO(
        @Schema(description = "该 Agent 当前完整的知识库绑定列表，覆盖旧列表；空数组表示清空全部绑定")
        @NotNull(message = "items 不能为空，清空绑定请传空数组")
        List<@Valid KnowledgeBindingItemDTO> items) {

    @Schema(description = "单个知识库绑定项")
    public record KnowledgeBindingItemDTO(
            @Schema(description = "知识库 ID，BIGINT 以字符串传输", example = "1900000000000000001")
            @NotBlank(message = "knowledgeBaseId 不能为空")
            @Pattern(regexp = "^[1-9]\\d{0,18}$", message = "knowledgeBaseId 格式不正确")
            String knowledgeBaseId,

            @Schema(description = "是否启用", example = "true")
            Boolean enabled,

            @Schema(description = "召回条数", example = "5")
            @Min(value = 1, message = "topK 必须大于 0")
            Integer topK,

            @Schema(description = "相似度阈值，取值 0~1", example = "0.75")
            @DecimalMin(value = "0.0", message = "scoreThreshold 不能小于 0")
            @DecimalMax(value = "1.0", message = "scoreThreshold 不能大于 1")
            BigDecimal scoreThreshold) {
    }
}
