package com.minicoze.server.knowledge.parser.pdf;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import org.springframework.stereotype.Component;

/**
 * Standard 策略（Phase 1）：版面/表格识别。
 *
 * <p>本轮（Phase 0）只落骨架：{@link #supports(PdfProbe)} 恒为 false，
 * 因此永远不会被路由到——不会改变现有解析结果。Phase 1 会把「表格候选页」
 * 交给 {@code minicoze-ai} 的 pdfplumber 子服务，失败时降级为 Fast。
 */
@Component
public class StandardPdfStrategy implements PdfParserStrategy {

    @Override
    public PdfStrategyKind kind() {
        return PdfStrategyKind.STANDARD;
    }

    @Override
    public boolean supports(PdfProbe probe) {
        // Phase 1 之前不具备表格识别能力：诚实返回 false，避免路由后必然降级
        return false;
    }

    @Override
    public PdfStrategyResult parse(PdfProbe probe) {
        throw new BusinessException(ErrorCode.DOCUMENT_PARSE_FAILED, "Standard 策略尚未启用");
    }
}