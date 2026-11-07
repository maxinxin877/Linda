package com.minicoze.server.knowledge.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 2.7 知识库统计。
 *
 * <p>与 {@link KbVO#getDocumentCount()} 的口径区别：
 * <ul>
 *   <li>{@code documentCount} 是既有契约列，<b>只统计 READY 文档</b>，是「检索就绪数」；</li>
 *   <li>本 VO 的 {@code totalDocs} 是该库<b>全部未软删文档数</b>，两者不可互换。</li>
 * </ul>
 *
 * <p>字段一律用 {@code Integer} 而非 {@code Long}：全局 Jackson 配置把所有
 * {@code Long} 序列化成字符串（为雪花 ID 保精度），统计数字用 Integer 才能
 * 直接以 JSON number 下发，前端无需做类型转换。
 */
@Schema(description = "知识库统计")
public record KbStatsVO(
        @Schema(description = "全部未软删文档数") Integer totalDocs,
        @Schema(description = "已就绪（READY）文档数") Integer readyDocs,
        @Schema(description = "失败（FAILED）文档数") Integer failedDocs,
        @Schema(description = "处理中（UPLOADED/PARSING/CHUNKING/EMBEDDING）文档数") Integer processingDocs,
        @Schema(description = "未软删切片总数") Integer totalChunks,
        @Schema(description = "启用中的切片数") Integer enabledChunks,
        @Schema(description = "未软删切片字符数合计") Integer totalChunkChars,
        @Schema(description = "已写入向量的切片数") Integer totalVectors,
        @Schema(description = "文档解析字符数合计") Integer totalParsedChars) {
}
