package com.minicoze.server.knowledge.parser;

import com.minicoze.server.knowledge.parser.pdf.PdfParseService;
import org.springframework.stereotype.Component;

/**
 * PDF 解析入口（薄壳）：把请求委托给 {@link PdfParseService}，由它在 PDF 内部
 * 按复杂度选策略（FAST / STANDARD / OCR / PRECISE）。
 *
 * <p>为什么保留这一层：{@link ParserRegistry} 的契约是「按文件类型选解析器」，
 * 这里仍必须是 pdf 类型的唯一实现；策略差异全部收在 {@code parser.pdf} 包里，
 * 这样新增策略不会影响 registry、切片器和切分预览。
 *
 * <p>失败语义沿用改造前：
 * 加载/解析异常 → 44017（{@code DOCUMENT_PARSE_FAILED}）；
 * 有页但完全没有文本层 → 44018（{@code DOCUMENT_NO_TEXT_LAYER}）。
 */
@Component
public class PdfDocumentParser implements DocumentParser {

    private final PdfParseService pdfParseService;

    public PdfDocumentParser(PdfParseService pdfParseService) {
        this.pdfParseService = pdfParseService;
    }

    @Override
    public boolean supports(String fileType) {
        return "pdf".equals(fileType);
    }

    @Override
    public ParsedDocument parse(byte[] bytes, String fileType) {
        return parse(bytes, fileType, com.minicoze.server.knowledge.parser.ParseConfig.defaults());
    }

    @Override
    public ParsedDocument parse(byte[] bytes, String fileType,
                                com.minicoze.server.knowledge.parser.ParseConfig config) {
        return pdfParseService.parse(bytes, config, true);
    }

    @Override
    public ParsedDocument parse(byte[] bytes, String fileType,
                                com.minicoze.server.knowledge.parser.ParseConfig config,
                                boolean allowExpensive) {
        return pdfParseService.parse(bytes, config, allowExpensive);
    }
}