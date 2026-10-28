package com.minicoze.server.knowledge.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.minicoze.server.common.exception.BusinessException;
import java.io.ByteArrayOutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 文档解析器：docx 解析、BOM 剥离、GB18030 回退。
 *
 * <p>🔴 BOM 与乱码都会直接进切片正文：BOM 会带着 {@code U+FEFF} 参与向量化，
 * GBK 文档按 UTF-8 解会变成乱码，两者都会让「检索命中了但答非所问」。
 */
@DisplayName("文档解析器")
class DocumentTextParserTest {

    private final DocumentTextParser parser = new DocumentTextParser();

    @Test
    @DisplayName("docx 解析出正文")
    void docxIsParsed() throws Exception {
        byte[] docx = docx("Return policy: refund within 30 days.");

        DocumentTextParser.ParsedText parsed = parser.parse(docx, "docx");

        assertThat(parsed.text()).contains("Return policy");
    }

    @Test
    @DisplayName("损坏的 docx → 明确报错，不是空文本")
    void brokenDocxFails() {
        assertThatThrownBy(() -> parser.parse("not a docx".getBytes(StandardCharsets.UTF_8), "docx"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("docx");
    }

    @Test
    @DisplayName("UTF-8 BOM 被剥掉，正文不以 U+FEFF 开头")
    void bomIsStripped() {
        byte[] withBom = concat(new byte[]{(byte) 0xEF, (byte) 0xBB, (byte) 0xBF},
                "退货政策".getBytes(StandardCharsets.UTF_8));

        DocumentTextParser.ParsedText parsed = parser.parse(withBom, "txt");

        assertThat(parsed.text()).isEqualTo("退货政策");
        assertThat(parsed.text().charAt(0)).isNotEqualTo('﻿');
    }

    @Test
    @DisplayName("GB18030 中文文档回退解码，不乱码")
    void gb18030Fallback() {
        byte[] gbk = "退货政策：30 天内可退".getBytes(Charset.forName("GB18030"));

        DocumentTextParser.ParsedText parsed = parser.parse(gbk, "txt");

        assertThat(parsed.text()).isEqualTo("退货政策：30 天内可退");
    }

    @Test
    @DisplayName("不支持的类型直接拒绝")
    void unsupportedTypeRejected() {
        assertThatThrownBy(() -> parser.parse("x".getBytes(StandardCharsets.UTF_8), "png"))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("PDF 改名成 .md → 解析阶段直接拒绝，不产出乱码正文")
    void pdfRenamedToMdRejected() {
        byte[] pdf = "%PDF-1.7\n%âãÏÓ".getBytes(StandardCharsets.ISO_8859_1);

        assertThatThrownBy(() -> parser.parse(pdf, "md"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不符");
    }

    @Test
    @DisplayName("md 解析出 Markdown 源码")
    void markdownIsParsed() {
        byte[] md = "# 标题\n\n正文。\n".getBytes(StandardCharsets.UTF_8);

        DocumentTextParser.ParsedText parsed = parser.parse(md, "md");

        assertThat(parsed.text()).contains("# 标题").contains("正文。");
    }

    @Test
    @DisplayName("含 NUL 字节的二进制改名成 .txt → 拒绝，不产出乱码正文")
    void binaryRenamedToTxtRejected() {
        byte[] binary = new byte[]{'a', 0, 'b', 1, 2, 3};

        assertThatThrownBy(() -> parser.parse(binary, "txt"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不符");
    }

    @Test
    @DisplayName("pdf 解析出正文，页数正确")
    void pdfIsParsed() throws Exception {
        byte[] pdf = pdf("Return policy: refund within 30 days.");

        DocumentTextParser.ParsedText parsed = parser.parse(pdf, "pdf");

        assertThat(parsed.text()).contains("Return policy");
        assertThat(parsed.pageCount()).isEqualTo(1);
    }

    private byte[] pdf(String text) throws Exception {
        try (PDDocument document = new PDDocument()) {
            PDPage page = new PDPage();
            document.addPage(page);
            try (PDPageContentStream stream = new PDPageContentStream(document, page)) {
                stream.beginText();
                stream.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                stream.newLineAtOffset(40, 700);
                stream.showText(text);
                stream.endText();
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            document.save(out);
            return out.toByteArray();
        }
    }

    private byte[] docx(String text) throws Exception {
        try (XWPFDocument document = new XWPFDocument()) {
            XWPFParagraph paragraph = document.createParagraph();
            paragraph.createRun().setText(text);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            document.write(out);
            return out.toByteArray();
        }
    }

    private byte[] concat(byte[] head, byte[] tail) {
        byte[] result = new byte[head.length + tail.length];
        System.arraycopy(head, 0, result, 0, head.length);
        System.arraycopy(tail, 0, result, head.length, tail.length);
        return result;
    }
}
