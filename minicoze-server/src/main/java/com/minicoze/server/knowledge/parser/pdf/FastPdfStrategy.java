package com.minicoze.server.knowledge.parser.pdf;

import com.minicoze.server.knowledge.parser.DocBlock;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Fast 策略：直接使用探测阶段的 PDFBox 抽取结果。
 *
 * <p>这是**唯一默认启用**的策略，也是所有其它策略的兜底：探测已经抽好了块，
 * 所以这里零额外成本，行为与改造前的 {@code PdfDocumentParser} 逐字节一致。
 */
@Component
public class FastPdfStrategy implements PdfParserStrategy {

    @Override
    public PdfStrategyKind kind() {
        return PdfStrategyKind.FAST;
    }

    @Override
    public boolean supports(PdfProbe probe) {
        return true;
    }

    @Override
    public PdfStrategyResult parse(PdfProbe probe, byte[] pdfBytes) {
        List<DocBlock> blocks = probe.blocks();
        return PdfStrategyResult.of(PdfStrategyKind.FAST, blocks);
    }
}