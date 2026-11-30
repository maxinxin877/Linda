package com.minicoze.server.knowledge.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/** 2.8 索引状态（前端约 2s 轮询，READY/FAILED 停止）。 */
@Schema(description = "索引状态")
public record IndexStatusVO(
        @Schema(description = "文档 ID（字符串雪花）") String docId,
        @Schema(description = "状态") String status,
        @Schema(description = "失败原因（脱敏）") String failedReason,
        @Schema(description = "失败阶段") String errorStage,
        @Schema(description = "进度") ProgressVO progress,
        @Schema(description = "切片总数") Integer totalChunks,
        @Schema(description = "切片总字符数") Long totalChars,
        @Schema(description = "PDF 页数") Integer pageCount,
        @Schema(description = "解析字符数") Long parsedChars,
        @Schema(description = "PDF 实际解析策略：FAST/STANDARD/OCR/PRECISE（非 PDF 为 null）")
        String parseStrategy,
        @Schema(description = "解析耗时（毫秒）") Integer parseMs,
        @Schema(description = "解析警告（质量门/降级原因，一行一条；无则为 null）")
        String parseWarnings) {

    /** embeddedChunks 由 chunk_vector 实时计数，表无进度列。 */
    @Schema(description = "索引进度")
    public record ProgressVO(
            @Schema(description = "当前阶段") String stage,
            @Schema(description = "切片总数") Integer totalChunks,
            @Schema(description = "已写入向量的切片数（实时计数）") Long embeddedChunks) {
    }
}