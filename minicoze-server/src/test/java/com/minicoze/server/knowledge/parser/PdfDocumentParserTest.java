package com.minicoze.server.knowledge.parser;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.knowledge.parser.pdf.FastPdfStrategy;
import com.minicoze.server.knowledge.parser.pdf.PdfParseProperties;
import com.minicoze.server.knowledge.parser.pdf.PdfParseService;
import com.minicoze.server.knowledge.parser.pdf.PdfQualityGate;
import com.minicoze.server.knowledge.parser.pdf.PdfTypeDetector;
import com.minicoze.server.knowledge.parser.pdf.PdfTypeDetector;
import com.minicoze.server.knowledge.parser.pdf.StandardPdfStrategy;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * PDF 解析。
 *
 * 🔴 这组测试钉的是「页码必须落在块上」：页码是检索命中后回答
 * 「这段来自第几页」的唯一依据，丢了就没法做引用定位。
 *
 * 另外钉住扫描件（无文本层）必须报 44018 而不是静默产出空结果 ——
 * 静默空结果在用户那里表现为「解析成功但什么都没有」，根本不知道是拍成了图片。
 */
@DisplayName("PDF 解析")
class PdfDocumentParserTest {

    private final PdfParseProperties properties = new PdfParseProperties();

    /** 缺省配置只开 fast：Standard 的客户端不可用，保证不会被路由到 */
    private final com.minicoze.server.knowledge.parser.pdf.PdfTableClient unavailableTableClient =
            new com.minicoze.server.knowledge.parser.pdf.PdfTableClient() {
                @Override
                public boolean available() {
                    return false;
                }

                @Override
                public TableExtraction extract(byte[] pdfBytes, java.util.List<Integer> pages) {
                    throw new IllegalStateException("表格服务未启用");
                }
            };

    private final PdfParseService pdfParseService = new PdfParseService(
            new PdfTypeDetector(),
            new PdfQualityGate(properties),
            properties,
            List.of(new FastPdfStrategy(),
                    new StandardPdfStrategy(unavailableTableClient, properties)),
            java.util.Optional.empty(),
            java.util.Optional.empty(),
            java.util.Optional.empty());

    private final PdfDocumentParser parser = new PdfDocumentParser(pdfParseService);

    private byte[] pdf(int pages, String... lines) throws IOException {
        try (PDDocument document = new PDDocument();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            for (int i = 0; i < pages; i++) {
                PDPage page = new PDPage();
                document.addPage(page);
                try (PDPageContentStream stream = new PDPageContentStream(document, page)) {
                    stream.beginText();
                    stream.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                    stream.newLineAtOffset(50, 700);
                    stream.showText(lines[i]);
                    stream.endText();
                }
            }
            document.save(out);
            return out.toByteArray();
        }
    }

    @Test
    @DisplayName("多页 PDF：页码逐页落在块上")
    void pageNumbersAttachToBlocks() throws IOException {
        byte[] bytes = pdf(2, "Page one content", "Page two content");

        ParsedDocument parsed = parser.parse(bytes, "pdf");

        assertThat(parsed.pageCount()).isEqualTo(2);
        assertThat(parsed.blocks()).isNotEmpty();
        assertThat(parsed.blocks().get(0).page()).isEqualTo(1);
        assertThat(parsed.blocks().get(parsed.blocks().size() - 1).page()).isEqualTo(2);
        assertThat(parsed.toPlainText()).contains("Page one content").contains("Page two content");
    }

    @Test
    @DisplayName("无文本层的 PDF（扫描件）→ 44018，不是静默空结果")
    void scannedPdfWithoutTextLayerFails() throws IOException {
        // 画一张「只有线条没有文字」的页：PDFBox 抽不出文本层
        byte[] bytes;
        try (PDDocument document = new PDDocument();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage();
            document.addPage(page);
            try (PDPageContentStream stream = new PDPageContentStream(document, page)) {
                stream.moveTo(50, 700);
                stream.lineTo(300, 700);
                stream.stroke();
            }
            document.save(out);
            bytes = out.toByteArray();
        }

        assertThatThrownBy(() -> parser.parse(bytes, "pdf"))
                .isInstanceOf(BusinessException.class)
                .satisfies(e -> assertThat(((BusinessException) e).getCode())
                        .isEqualTo(ErrorCode.DOCUMENT_NO_TEXT_LAYER.getCode()));
    }

    @Test
    @DisplayName("加密 PDF → 44017，文案提示已加密（不是笼统的“解析失败”）")
    void encryptedPdfFailsWithClearMessage() throws IOException {
        byte[] bytes;
        try (PDDocument document = new PDDocument();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage();
            document.addPage(page);
            try (PDPageContentStream stream = new PDPageContentStream(document, page)) {
                stream.beginText();
                stream.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                stream.newLineAtOffset(50, 700);
                stream.showText("Encrypted content");
                stream.endText();
            }
            document.protect(new StandardProtectionPolicy(
                    "owner-password", "user-password", new AccessPermission()));
            document.save(out);
            bytes = out.toByteArray();
        }

        assertThatThrownBy(() -> parser.parse(bytes, "pdf"))
                .isInstanceOf(BusinessException.class)
                .satisfies(e -> {
                    BusinessException ex = (BusinessException) e;
                    assertThat(ex.getCode()).isEqualTo(ErrorCode.DOCUMENT_PARSE_FAILED.getCode());
                    assertThat(ex.getMessage()).contains("加密");
                });
    }

    @Test
    @DisplayName("页数上限在逐页抽取前生效：探测阶段就拒绝，不解析整篇")
    void detectorRejectsTooManyPagesBeforeExtraction() throws IOException {
        PdfParseProperties tight = new PdfParseProperties();
        tight.setMaxPages(1);
        PdfTypeDetector detector = new PdfTypeDetector(tight);

        assertThatThrownBy(() -> detector.probe(pdf(2, "a", "b")))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("页数超过上限");
    }

    @Test
    @DisplayName("坏字节 → 44017（解析失败），不是别的异常")
    void corruptBytesFailWithParseError() {
        assertThatThrownBy(() -> parser.parse("not a pdf".getBytes(), "pdf"))
                .isInstanceOf(BusinessException.class)
                .satisfies(e -> assertThat(((BusinessException) e).getCode())
                        .isEqualTo(ErrorCode.DOCUMENT_PARSE_FAILED.getCode()));
    }

    @Test
    @DisplayName("解析结果能直接喂给切片器")
    void parsedDocumentIsChunkable() throws IOException {
        byte[] bytes = pdf(1, "Hello content");

        ParsedDocument parsed = parser.parse(bytes, "pdf");

        assertThat(parsed.isEmpty()).isFalse();
        assertThat(parsed.blocks()).allSatisfy(b -> assertThat(b.type()).isNotNull());
        assertThat(parsed.blocks().stream().map(DocBlock::page)).allMatch(p -> p != null);
    }

    @Test
    @DisplayName("支持的类型只有 pdf")
    void supportsOnlyPdf() {
        assertThat(parser.supports("pdf")).isTrue();
        assertThat(parser.supports("docx")).isFalse();
        assertThat(parser.supports("txt")).isFalse();
    }

    @Test
    @DisplayName("页数为 0 的空文档不产生块")
    void emptyDocumentHasNoBlocks() throws IOException {
        byte[] bytes;
        try (PDDocument document = new PDDocument();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            document.save(out);
            bytes = out.toByteArray();
        }

        ParsedDocument parsed = parser.parse(bytes, "pdf");

        assertThat(parsed.pageCount()).isZero();
        assertThat(parsed.blocks()).isEmpty();
    }

    @Test
    @DisplayName("缺省配置只走 FAST，并记录策略与耗时（可观测字段）")
    void fastStrategyIsRecorded() throws IOException {
        ParsedDocument parsed = parser.parse(pdf(1, "Hello content"), "pdf");

        assertThat(parsed.strategy()).isEqualTo("FAST");
        assertThat(parsed.parseMs()).isGreaterThanOrEqualTo(0);
        assertThat(parsed.warnings()).isNotNull();
    }

    @Test
    @DisplayName("超过 max-pages → 44017，并说明是页数超限")
    void tooManyPagesFailsFast() throws IOException {
        properties.setMaxPages(1);

        assertThatThrownBy(() -> parser.parse(pdf(2, "a", "b"), "pdf"))
                .isInstanceOf(BusinessException.class)
                .satisfies(e -> {
                    BusinessException ex = (BusinessException) e;
                    assertThat(ex.getCode()).isEqualTo(ErrorCode.DOCUMENT_PARSE_FAILED.getCode());
                    assertThat(ex.getMessage()).contains("页数超过上限");
                });
    }

    @Test
    @DisplayName("扫描件错误文案点明「疑似扫描件」，不再只说不支持")
    void scannedPdfMessageMentionsScan() throws IOException {
        byte[] bytes;
        try (PDDocument document = new PDDocument();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage();
            document.addPage(page);
            try (PDPageContentStream stream = new PDPageContentStream(document, page)) {
                stream.moveTo(50, 700);
                stream.lineTo(300, 700);
                stream.stroke();
            }
            document.save(out);
            bytes = out.toByteArray();
        }

        assertThatThrownBy(() -> parser.parse(bytes, "pdf"))
                .isInstanceOf(BusinessException.class)
                .satisfies(e -> assertThat(((BusinessException) e).getMessage())
                        .contains("扫描件"));
    }
}
