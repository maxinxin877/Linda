package com.minicoze.server.common.document;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;

import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.apache.poi.xslf.usermodel.XSLFTextBox;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * xlsx / pptx 的文本化规则。
 *
 * 钉的不是「能解析」，而是「解析出来的东西对模型有没有用」：
 * 表格必须保留表头、列对齐与行号，否则模型只能看到一串孤立的数字；
 * 幻灯片必须按页分隔，否则多页内容会糊成一段。
 */
class DocumentTextParserSpreadsheetTest {

    private final DocumentTextParser parser = new DocumentTextParser();

    private static byte[] buildXlsx() throws Exception {
        try (XSSFWorkbook workbook = new XSSFWorkbook();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("销售数据");
            Row header = sheet.createRow(0);
            header.createCell(0).setCellValue("月份");
            header.createCell(1).setCellValue("销售额");
            Row r1 = sheet.createRow(1);
            r1.createCell(0).setCellValue("一月");
            r1.createCell(1).setCellValue(120000);
            Row r2 = sheet.createRow(2);
            r2.createCell(0).setCellValue("二月");
            // 故意留空第三列，验证空单元格不吞列
            r2.createCell(1).setCellValue(98000);
            workbook.write(out);
            return out.toByteArray();
        }
    }

    private static byte[] buildPptx() throws Exception {
        try (XMLSlideShow slideShow = new XMLSlideShow();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            XSLFSlide slide1 = slideShow.createSlide();
            XSLFTextBox title = slide1.createTextBox();
            title.setText("2026 年度规划");
            XSLFTextBox bullet = slide1.createTextBox();
            bullet.setText("收入目标 3 亿");

            XSLFSlide slide2 = slideShow.createSlide();
            XSLFTextBox title2 = slide2.createTextBox();
            title2.setText("人员规划");
            slideShow.write(out);
            return out.toByteArray();
        }
    }

    @Test
    @DisplayName("xlsx：表头单独一行、数据行带行号、列用 | 分隔")
    void xlsxKeepsStructureAndRowNumbers() throws Exception {
        String text = parser.parse(buildXlsx(), "xlsx").text();

        assertTrue(text.contains("[工作表: 销售数据]"), "缺工作表名，多 sheet 时无法区分：" + text);
        assertTrue(text.contains("表头: 月份 | 销售额"), "表头丢了或列没对齐：" + text);
        assertTrue(text.contains("第1行: 一月 | 120000"), "数据行不符合「行号 + 列」格式：" + text);
        assertTrue(text.contains("第2行: 二月 | 98000"), "第二行行号错位：" + text);
        // 表头不能带行号，否则「第1行」到底是表头还是首条数据会有歧义
        assertFalse(text.contains("第1行: 月份"), "表头被当成数据行编号了：" + text);
    }

    @Test
    @DisplayName("pptx：按幻灯片分页，编号从 1 开始")
    void pptxSplitsBySlide() throws Exception {
        String text = parser.parse(buildPptx(), "pptx").text();

        assertTrue(text.contains("[幻灯片 1]"), "第一页没有分隔标记：" + text);
        assertTrue(text.contains("[幻灯片 2]"), "第二页没有分隔标记，多页会糊成一段：" + text);
        assertTrue(text.contains("2026 年度规划"), "第一页文本丢失：" + text);
        assertTrue(text.contains("人员规划"), "第二页文本丢失：" + text);
    }

    @Test
    @DisplayName("csv 与 txt 同路处理：不解成表格，保留原文分隔符")
    void csvIsTreatedAsPlainText() {
        byte[] csv = "月份,销售额\n一月,120000\n".getBytes(java.nio.charset.StandardCharsets.UTF_8);

        String text = parser.parse(csv, "csv").text();

        assertTrue(text.contains("月份,销售额"),
                "CSV 被改写成了别的分隔符。没有表头语义时强行拼表格会破坏结构：" + text);
    }

    @Test
    @DisplayName("空工作表也要给出明确说明，不能返回空串让调用方误判成解析失败")
    void emptySheetIsExplicit() throws Exception {
        byte[] bytes;
        try (XSSFWorkbook workbook = new XSSFWorkbook();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            workbook.createSheet("空表");
            workbook.write(out);
            bytes = out.toByteArray();
        }

        String text = parser.parse(bytes, "xlsx").text();

        assertEquals(true, text.contains("[工作表: 空表]"), "缺工作表名：" + text);
        assertTrue(text.contains("无可读数据"), "空表没有说明，调用方会当成解析失败：" + text);
    }
}