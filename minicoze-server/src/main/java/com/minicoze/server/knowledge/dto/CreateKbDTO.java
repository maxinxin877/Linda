package com.minicoze.server.knowledge.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 2.1 创建知识库入参。 */
@Schema(description = "创建知识库入参")
public record CreateKbDTO(
        @Schema(description = "库名，1~64 字符，全局唯一（大小写不敏感）", example = "产品手册库")
        @NotBlank @Size(max = 64) String name,

        @Schema(description = "描述，缺省空串", example = "v1 产品 FAQ")
        @Size(max = 2000) String description,

        @Schema(description = "Embedding 模型配置 ID（model_config.id，字符串雪花）；prod/test 必填", example = "1900000000000000001")
        String embeddingModelId) {
}