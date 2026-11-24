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
        @Schema(description = "库级默认召回条数；null = 继承全局默认") Integer defaultTopK,
        @Schema(description = "库级默认最小相似度；null = 继承全局默认") Double defaultScoreThreshold,
        @Schema(description = "库级默认切片配置；null = 不设默认，新登记文档走全局默认档")
        ChunkConfigVO chunkConfig,
        @Schema(description = "库级解析配置；null = 全关（不清理、不做表格双版本、不加上下文）")
        ParseConfigVO parseConfig,
        @Schema(description = "混合检索权重 0~1；null = 继承全局默认 0（纯向量）")
        Double hybridAlpha,

        @Schema(description = "单文档命中上限（0~50）；null = 继承全局默认（per-doc-limit，默认 2）；"
                + "0 = 该库显式关闭限额")
        Integer maxHitsPerDocument,
        @Schema(description = "图标类型：emoji / image") String iconType,
        @Schema(description = "图标值：emoji 字符或图片 URL") String iconValue,
        @Schema(description = "当前生效的召回条数（库级优先，否则全局默认）") Integer effectiveTopK,
        @Schema(description = "当前生效的最小相似度（库级优先，否则全局默认）") Double effectiveMinScore,
        @Schema(description = "当前生效的混合检索权重（库级优先，否则全局默认 0）") Double effectiveHybridAlpha,
        @Schema(description = "创建时间") LocalDateTime createdAt,
        @Schema(description = "最后更新时间（改名/改描述/状态变更/文档增删都会刷新）") LocalDateTime updatedAt) {
}
