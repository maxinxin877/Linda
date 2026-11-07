package com.minicoze.server.knowledge.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDateTime;

/** 知识库视图。 */
@Schema(description = "知识库")
public record KbVO(
        @Schema(description = "知识库 ID（字符串雪花）") String kbId,
        @Schema(description = "库名") String name,
        @Schema(description = "描述") String description,
        @Schema(description = "Embedding 模型配置 ID（字符串雪花，存量库可能为 null）") String embeddingModelId,
        @Schema(description = "模型名快照") String embeddingModel,
        @Schema(description = "冻结的向量维度") Integer embeddingDim,
        @Schema(description = "状态 ACTIVE/DISABLED") String status,
        @Schema(description = "文档数（仅统计已 READY 的文档）") Integer documentCount,
        @Schema(description = "创建时间") LocalDateTime createdAt,
        @Schema(description = "最后更新时间（改名/改描述/状态变更/文档增删都会刷新）") LocalDateTime updatedAt) {
}