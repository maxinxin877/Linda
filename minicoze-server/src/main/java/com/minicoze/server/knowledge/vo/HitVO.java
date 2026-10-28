package com.minicoze.server.knowledge.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/** 检索命中项；score = 1 - cosine_distance，按 score 降序（distance 升序）。 */
@Schema(description = "检索命中")
public record HitVO(
        @Schema(description = "切片 ID（字符串雪花）") String chunkId,
        @Schema(description = "切片内容") String content,
        @Schema(description = "文档 ID（字符串雪花）") String documentId,
        @Schema(description = "文档名") String documentName,
        @Schema(description = "知识库 ID（字符串雪花）") String kbId,
        @Schema(description = "知识库名") String kbName,
        @Schema(description = "相似度（1 - distance）") double score) {
}