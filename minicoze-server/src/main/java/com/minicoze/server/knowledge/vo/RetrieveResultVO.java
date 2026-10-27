package com.minicoze.server.knowledge.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/** 检索结果；0 命中为正常结果（code=0，returnedCount=0）。 */
@Schema(description = "检索结果")
public record RetrieveResultVO(
        @Schema(description = "原始检索文本") String query,
        @Schema(description = "命中条数") int returnedCount,
        @Schema(description = "最高相似度，0 命中时为 null") Float top1Score,
        @Schema(description = "命中列表（跨库全局排序，截断到 topK）") List<HitVO> hits) {
}