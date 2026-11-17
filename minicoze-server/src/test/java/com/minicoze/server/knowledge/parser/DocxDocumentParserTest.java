package com.minicoze.server.knowledge.parser;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * DOCX 解析。
 *
 * 🔴 钉的是「段落与表格按原始顺序」：Word 里段落和表格是交错的，
 * 顺序错了语义就乱了（表格跑到段落前面，读起来完全不是原文）。
 */
@DisplayName("DOCX 解析")
class DocxDocumentParserTest {

    private final DocxDocumentParser parser = new DocxDocumentParser();

    private byte[] docx() throws IOException {
        try (XWPFDocument document = new XWPFDocument();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            XWPFParagraph heading = document.createParagraph();
            heading.setStyle("Heading1");
            heading.createRun().setText("安装指南");

            XWPFParagraph body = document.createParagraph();
            body.createRun().setText("用 apt 安装。");

            XWPFTable table = document.createTable(2, 2);
            table.getRow(0).getCell(0).setText("名称");
            table.getRow(0).getCell(1).setText("说明");
            table.getRow(1).getCell(0).setText("timeout");
            table.getRow(1).getCell(1).setText("超时秒数");

            XWPFParagraph after = document.createParagraph();
            after.createRun().setText("表格后面的正文。");

            document.write(out);
            return out.toByteArray();
        }
    }

    @Test
    @DisplayName("标题 / 段落 / 表格按原始顺序变成三种块")
    void blocksKeepDocumentOrder() throws IOException {
        ParsedDocument parsed = parser.parse(docx(), "docx");

        assertThat(parsed.blocks()).hasSize(4);
        assertThat(parsed.blocks().get(0).type()).isEqualTo(BlockType.HEADING);
        assertThat(parsed.blocks().get(0).level()).isEqualTo(1);
        assertThat(parsed.blocks().get(0).text()).isEqualTo("安装指南");
        assertThat(parsed.blocks().get(1).type()).isEqualTo(BlockType.PARAGRAPH);
        assertThat(parsed.blocks().get(2).type()).isEqualTo(BlockType.TABLE);
        assertThat(parsed.blocks().get(3).type()).isEqualTo(BlockType.PARAGRAPH);
        assertThat(parsed.blocks().get(3).text()).isEqualTo("表格后面的正文。");
    }

    @Test
    @DisplayName("表格渲染成 markdown 行：表头下面有分隔线")
    void tableRenderedAsMarkdown() throws IOException {
        ParsedDocument parsed = parser.parse(docx(), "docx");

        String table = parsed.blocks().get(2).text();
        assertThat(table).contains("| 名称 | 说明 |");
        assertThat(table).contains("| --- | --- |");
        assertThat(table).contains("| timeout | 超时秒数 |");
    }

    @Test
    @DisplayName("表格是原子块：不跨块切断")
    void tableIsAtomic() throws IOException {
        ParsedDocument parsed = parser.parse(docx(), "docx");

        assertThat(parsed.blocks().get(2).isAtomic()).isTrue();
        assertThat(parsed.blocks().get(1).isAtomic()).isFalse();
    }

    @Test
    @DisplayName("DOCX 没有稳定页码：page 恒为 null")
    void docxHasNoPageNumbers() throws IOException {
        ParsedDocument parsed = parser.parse(docx(), "docx");

        assertThat(parsed.pageCount()).isZero();
        assertThat(parsed.blocks()).allSatisfy(b -> assertThat(b.page()).isNull());
    }

    @Test
    @DisplayName("中文 Word 的样式 ID（数字）也能认成标题")
    void chineseHeadingStyleIdRecognized() throws IOException {
        byte[] bytes;
        try (XWPFDocument document = new XWPFDocument();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            XWPFParagraph heading = document.createParagraph();
            heading.setStyle("1");
            heading.createRun().setText("中文标题");
            document.write(out);
            bytes = out.toByteArray();
        }

        ParsedDocument parsed = parser.parse(bytes, "docx");

        assertThat(parsed.blocks()).hasSize(1);
        assertThat(parsed.blocks().get(0).type()).isEqualTo(BlockType.HEADING);
        assertThat(parsed.blocks().get(0).level()).isEqualTo(1);
    }

    @Test
    @DisplayName("坏字节 → 44017")
    void corruptBytesFailWithParseError() {
        assertThatThrownBy(() -> parser.parse("not a docx".getBytes(), "docx"))
                .isInstanceOf(BusinessException.class)
                .satisfies(e -> assertThat(((BusinessException) e).getCode())
                        .isEqualTo(ErrorCode.DOCUMENT_PARSE_FAILED.getCode()));
    }

    @Test
    @DisplayName("支持的类型只有 docx")
    void supportsOnlyDocx() {
        assertThat(parser.supports("docx")).isTrue();
        assertThat(parser.supports("doc")).isFalse();
        assertThat(parser.supports("pdf")).isFalse();
    }

    @Test
    @DisplayName("空文档 → 空块序列，不抛异常")
    void emptyDocumentHasNoBlocks() throws IOException {
        byte[] bytes;
        try (XWPFDocument document = new XWPFDocument();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            document.write(out);
            bytes = out.toByteArray();
        }

        ParsedDocument parsed = parser.parse(bytes, "docx");

        assertThat(parsed.blocks()).isEmpty();
        assertThat(parsed.isEmpty()).isTrue();
    }
}
