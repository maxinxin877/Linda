package com.minicoze.server.modelmanagement.vo;

import java.time.OffsetDateTime;

import com.fasterxml.jackson.annotation.JsonFormat;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 模型配置出参。
 *
 * <p>🔴 <b>与密钥相关的字段只有 {@code apiKeyPrefix}</b>。新增字段前先问一句：
 * "这个值能不能反推出 Key？" 能就不许加。
 */
public record ModelConfigVO(

        @Schema(description = "模型配置 ID（字符串）", example = "1900000000000002001")
        String id,

        @Schema(description = "服务商编码", example = "deepseek")
        String providerCode,

        @Schema(description = "服务商名称（关联补全）", example = "DeepSeek（深度求索）")
        String providerName,

        @Schema(description = "模型展示名", example = "DeepSeek 生产环境")
        String name,

        @Schema(description = "实际调用模型标识", example = "deepseek-chat")
        String modelName,

        @Schema(description = "模型类型：chat / embedding / vision / video / rerank", example = "chat")
        String modelType,

        @Schema(description = "向量维度，仅 embedding 有值", example = "1024")
        Integer embeddingDim,
        /** 该模型支持的向量维度档位（CSV 文本）；null = 仅支持 embeddingDim */
        String embeddingDims,

        @Schema(description = "覆盖的 Base URL；为空表示继承服务商", example = "https://api.deepseek.com/v1")
        String baseUrl,

        @Schema(description = "脱敏 Key 前缀（唯一与 Key 相关的字段）", example = "sk-x****")
        String apiKeyPrefix,

        @Schema(description = "状态", example = "active")
        String status,

        @Schema(description = "备注")
        String remark,

        @Schema(description = "创建时间（+08:00）", example = "2026-10-15T10:00:00+08:00")
        @JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ssXXX")
        OffsetDateTime createdAt,

        @Schema(description = "更新时间（+08:00）", example = "2026-10-15T10:00:00+08:00")
        @JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ssXXX")
        OffsetDateTime updatedAt) {
}
