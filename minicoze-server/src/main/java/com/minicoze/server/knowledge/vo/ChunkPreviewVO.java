package com.minicoze.server.knowledge.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/**
 * 切分预览结果（D2′）：不落库，纯计算。
 *
 * <p>{@code chunkOrd} 与落库切片的 ord 同一口径（1-based 顺序号）：
 * 同 docId + 同请求配置 + 文档无快照时，预览第 N 块就是 reparse 后
 * 落库的第 N 片 —— 这是验收口径，写进契约断言。
 */
@Schema(description = "切分预览结果")
public record ChunkPreviewVO(
        @Schema(description = "预览口径下会切出的总块数") int totalChunks,

        @Schema(description = "总字符数（切分前清洗后的正文）") long totalChars,

        @Schema(description = "是否因 limit 被截断（true 时 chunks 只是前 limit 块）") boolean truncated,

        @Schema(description = "预览块（最多 limit 条）") List<PreviewChunk> chunks) {

    @Schema(description = "预览块")
    public record PreviewChunk(
            @Schema(description = "块序号（1-based，与落库切片 ord 同口径）") int chunkOrd,

            @Schema(description = "块正文（超 500 字符截断）") String content,

            @Schema(description = "块完整长度") int charCount,

            @Schema(description = "起始页（PDF 才有，default 档恒 null）") Integer pageStart,

            @Schema(description = "结束页（PDF 才有，default 档恒 null）") Integer pageEnd,

            @Schema(description = "本块正文里的块类型（markdown/custom 档；default 档恒空）")
            List<String> blockTypes) {
    }
}
