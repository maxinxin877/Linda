package com.minicoze.server.knowledge.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/** 切片视图（2.10 只读）。 */
@Schema(description = "知识库切片")
public record ChunkVO(
        @Schema(description = "切片 ID（字符串雪花）") String chunkId,
        @Schema(description = "文档内序号（从 0 开始）") Integer chunkOrd,
        @Schema(description = "切片内容") String content,
        @Schema(description = "字符数") Integer charCount,
        @Schema(description = "是否启用（一期恒 true）") Boolean enabled) {
}