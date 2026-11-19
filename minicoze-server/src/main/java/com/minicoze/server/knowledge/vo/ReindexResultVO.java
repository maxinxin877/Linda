package com.minicoze.server.knowledge.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/**
 * 库级重建索引结果。
 *
 * 计数是「文档」粒度的，不是切片粒度：一个文档可能重建了 20 个切片，
 * 仍然只算 1 个 processed。切片粒度单独给 processedChunks。
 *
 * 逐条问题（issues）承载「为什么跳过 / 为什么失败」：跳过不等于没问题，
 * 不给原因的话调用方只能看到计数对不上，却无从判断是自己参数传错还是库里本来就有坏数据。
 */
@Schema(description = "库级重建索引结果")
public record ReindexResultVO(
        @Schema(description = "知识库 ID") Long kbId,

        @Schema(description = "成功处理的文档数") Integer processed,

        @Schema(description = "成功重建的切片（向量）数") Integer processedChunks,

        @Schema(description = "跳过的文档数") Integer skipped,

        @Schema(description = "失败的文档数") Integer failed,

        @Schema(description = "失败文档 ID（字符串雪花）") List<String> failedDocIds,

        @Schema(description = "逐条问题：跳过与失败的原因") List<IssueVO> issues,

        @Schema(description = "耗时（毫秒）") Long costMs) {

    /**
     * 单条问题。
     *
     * {@code documentId} 为 null 表示库级问题（例如维度不在白名单），
     * 与具体文档无关。
     */
    @Schema(description = "重建过程中的一条问题")
    public record IssueVO(
            @Schema(description = "文档 ID（字符串雪花）；库级问题为 null") String documentId,

            @Schema(description = "问题类型：SKIP / FAIL / KB") String stage,

            @Schema(description = "业务错误码；无则 null") Integer code,

            @Schema(description = "原因说明") String reason) {
    }
}
