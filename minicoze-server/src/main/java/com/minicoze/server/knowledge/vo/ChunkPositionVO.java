package com.minicoze.server.knowledge.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/** 活跃切片在未筛选文档列表中的位置。 */
public record ChunkPositionVO(
        @Schema(description = "目标所在页，从 1 开始") long page,
        @Schema(description = "切片原始序号，从 0 开始") int chunkOrd) {
}
