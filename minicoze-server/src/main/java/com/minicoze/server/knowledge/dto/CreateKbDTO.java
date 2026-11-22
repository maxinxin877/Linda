package com.minicoze.server.knowledge.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 2.1 创建知识库入参。
 *
 * <p>库级检索参数（defaultTopK / defaultScoreThreshold）可空：null = 继承全局默认
 * （topK 5 / minScore 0.35），存量库无需回填。
 *
 * <p>图标：iconType ∈ {emoji, image}；iconValue 存 emoji 字符或图片 URL。
 */
@Schema(description = "创建知识库入参")
public record CreateKbDTO(
        @Schema(description = "库名，1~64 字符，全局唯一（大小写不敏感）", example = "产品手册库")
        @NotBlank @Size(min = 1, max = 64) String name,

        @Schema(description = "描述，缺省空串", example = "v1 产品 FAQ")
        @Size(max = 2000) String description,

        @Schema(description = "Embedding 模型配置 ID（model_config.id，字符串雪花）；prod/test 必填", example = "1900000000000000001")
        String embeddingModelId,

        @Schema(description = "向量维度；不传 = 用模型配置的默认维度。必须在该模型支持的档位内（见 model_config.embedding_dims）", example = "1024")
        Integer embeddingDim,

        @Schema(description = "库级默认召回条数（1~20）；不传 = 继承全局默认 5", example = "5")
        Integer defaultTopK,

        @Schema(description = "库级默认最小相似度（0~1）；不传 = 继承全局默认 0.35", example = "0.35")
        Double defaultScoreThreshold,

        @Schema(description = "图标类型：emoji / image", example = "emoji")
        String iconType,

        @Schema(description = "图标值：emoji 字符或图片 URL（http/https）", example = "📘")
        @Size(max = 512) String iconValue,

        @Schema(description = "库级默认切片配置；不传 = 用全局默认档")
        ChunkConfigDTO chunkConfig,

        @Schema(description = "库级解析配置；不传 = 全关")
        ParseConfigDTO parseConfig,

        @Schema(description = "混合检索权重（0~1）；不传 = 继承全局默认 0（纯向量）", example = "0.3")
        Double hybridAlpha,

        @Schema(description = "单文档命中上限（0~50）；不传 = 继承全局默认（per-doc-limit，默认 2）；"
                + "0 = 该库显式关闭限额", example = "2")
        Integer maxHitsPerDocument) {

    /** 不带切分/解析/混合配置的构造（兼容旧调用点） */
    public CreateKbDTO(String name, String description, String embeddingModelId, Integer embeddingDim,
                       Integer defaultTopK, Double defaultScoreThreshold,
                       String iconType, String iconValue) {
        this(name, description, embeddingModelId, embeddingDim, defaultTopK, defaultScoreThreshold,
                iconType, iconValue, null, null, null, null);
    }
}
