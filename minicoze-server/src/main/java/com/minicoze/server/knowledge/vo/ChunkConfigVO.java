package com.minicoze.server.knowledge.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 切片配置视图。
 *
 * @param strategy  切分策略：default / markdown / custom
 * @param chunkSize 切片大小（绝对字符）
 * @param overlap   重叠字符数
 * @param boundary  切片边界：char / sentence / paragraph
 */
@Schema(description = "切片配置")
public record ChunkConfigVO(
        @Schema(description = "切分策略：default / markdown / custom") String strategy,
        @Schema(description = "切片大小（绝对字符）") Integer chunkSize,
        @Schema(description = "重叠字符数") Integer overlap,
        @Schema(description = "切片边界：char / sentence / paragraph") String boundary) {
}
