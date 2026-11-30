package com.minicoze.server.knowledge.parser.pdf;

import com.minicoze.server.knowledge.parser.DocBlock;
import java.util.List;

/**
 * 单个策略的产出。
 *
 * @param kind     实际执行的策略
 * @param blocks   块序列（沿用 {@link com.minicoze.server.knowledge.parser.ParsedDocument} 的契约）
 * @param warnings 非致命问题（质量提示、降级原因），最终落到 {@code knowledge_document.parse_warnings}
 */
public record PdfStrategyResult(PdfStrategyKind kind, List<DocBlock> blocks, List<String> warnings) {

    public PdfStrategyResult {
        blocks = blocks == null ? List.of() : List.copyOf(blocks);
        warnings = warnings == null ? List.of() : List.copyOf(warnings);
    }

    public static PdfStrategyResult of(PdfStrategyKind kind, List<DocBlock> blocks) {
        return new PdfStrategyResult(kind, blocks, List.of());
    }
}