package com.minicoze.server.knowledge.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDateTime;

/** 文档视图（2.6 登记返回 + 2.7 列表项）。 */
@Schema(description = "知识库文档")
public record DocVO(
        @Schema(description = "文档 ID（字符串雪花）") String docId,
        @Schema(description = "所属知识库 ID（字符串雪花）") String kbId,
        @Schema(description = "原始文件名") String originalName,
        @Schema(description = "文件类型") String fileType,
        @Schema(description = "文件大小（字节）") Long fileSize,
        @Schema(description = "状态 UPLOADED/PARSING/CHUNKING/EMBEDDING/READY/FAILED") String status,
        @Schema(description = "索引状态（与 status 同值，前端轮询用）") String indexStatus,
        @Schema(description = "失败原因（脱敏）") String failedReason,
        @Schema(description = "失败阶段 PARSING/CHUNKING/EMBEDDING") String errorStage,
        @Schema(description = "PDF 页数") Integer pageCount,
        @Schema(description = "解析字符数") Long parsedChars,
        @Schema(description = "切片总数") Integer totalChunks,
        @Schema(description = "切片总字符数") Long totalChars,
        @Schema(description = "切片配置快照：{strategy,chunkSize,overlap,boundary}；为空按全局默认档处理")
        ChunkConfigVO chunkConfig,
        @Schema(description = "解析配置快照；null = 全关（不清理、不做表格双版本、不加上下文）")
        ParseConfigVO parseConfig,
        @Schema(description = "创建时间") LocalDateTime createdAt,
        @Schema(description = "最后更新时间（解析/切片/向量化推进时刷新）") LocalDateTime updatedAt) {
}