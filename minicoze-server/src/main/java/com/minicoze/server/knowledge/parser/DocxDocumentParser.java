package com.minicoze.server.knowledge.parser;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.poi.xwpf.usermodel.IBodyElement;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.springframework.stereotype.Component;

/**
 * DOCX 提取器：POI XWPF → 块序列。
 *
 * 按 {@code getBodyElements()} 的原始顺序遍历（Word 里的段落与表格是交错的，
 * 顺序错了语义就乱了），标题按样式名/样式 ID 判定，表格渲染成 markdown 行。
 *
 * DOCX 没有稳定页码（页码取决于排版与纸张，POI 不做渲染），所以 page 恒为 null。
 */
@Component
public class DocxDocumentParser implements DocumentParser {

    /**
     * 标题样式：归一化后形如 {@code heading1} / {@code 标题1} / {@code 1}。
     *
     * 三种都要认：英文 Word 的样式名是 "Heading 1"，中文 Word 是 "标题 1"，
     * 而中文 Word 的样式 ID 恰恰是 "1"。只认一种会漏掉一半的中文文档。
     */
    private static final Pattern HEADING_STYLE = Pattern.compile("^(?:heading|标题)?(\\d{1,2})$");

    @Override
    public boolean supports(String fileType) {
        return "docx".equals(fileType);
    }

    @Override
    public ParsedDocument parse(byte[] bytes, String fileType) {
        List<DocBlock> blocks = new ArrayList<>();
        try (XWPFDocument document = new XWPFDocument(new ByteArrayInputStream(bytes))) {
            for (IBodyElement element : document.getBodyElements()) {
                if (element instanceof XWPFParagraph paragraph) {
                    addParagraph(blocks, paragraph);
                } else if (element instanceof XWPFTable table) {
                    String text = renderTable(table);
                    if (!text.isBlank()) {
                        blocks.add(DocBlock.table(text, null));
                    }
                }
            }
            return new ParsedDocument("docx", 0, blocks);
        } catch (IOException | RuntimeException e) {
            throw new BusinessException(ErrorCode.DOCUMENT_PARSE_FAILED,
                    "docx 解析失败：" + e.getMessage());
        }
    }

    private void addParagraph(List<DocBlock> blocks, XWPFParagraph paragraph) {
        String text = paragraph.getText();
        if (text == null || text.isBlank()) {
            return;
        }
        int level = headingLevel(paragraph);
        if (level > 0) {
            blocks.add(DocBlock.heading(text.strip(), level, null));
        } else {
            blocks.add(DocBlock.paragraph(text.strip(), null));
        }
    }

    /** 标题层级：先看样式名，再看样式 ID；都不是标题返回 0 */
    private int headingLevel(XWPFParagraph paragraph) {
        Integer level = matchHeading(paragraph.getStyle());
        if (level == null) {
            level = matchHeading(paragraph.getStyleID());
        }
        return level == null ? 0 : level;
    }

    private Integer matchHeading(String style) {
        if (style == null || style.isBlank()) {
            return null;
        }
        String normalized = style.replaceAll("\\s+", "").toLowerCase(Locale.ROOT);
        Matcher matcher = HEADING_STYLE.matcher(normalized);
        if (!matcher.matches()) {
            return null;
        }
        int level = Integer.parseInt(matcher.group(1));
        // 层级 1-6 才算标题：更大的数字是自定义样式，不是标题层级
        return (level >= 1 && level <= 6) ? level : null;
    }

    /** 表格渲染成 markdown 行：表头下面补一行分隔线，列数一致 */
    private String renderTable(XWPFTable table) {
        StringBuilder sb = new StringBuilder();
        boolean first = true;
        for (XWPFTableRow row : table.getRows()) {
            List<String> cells = new ArrayList<>();
            for (XWPFTableCell cell : row.getTableCells()) {
                cells.add(cellText(cell));
            }
            if (cells.isEmpty()) {
                continue;
            }
            sb.append(renderRow(cells));
            if (first) {
                // 分隔行的列数必须与表头一致，否则这张表在 markdown 渲染器里是坏的
                List<String> separators = new ArrayList<>(cells.size());
                for (int i = 0; i < cells.size(); i++) {
                    separators.add("---");
                }
                sb.append(renderRow(separators));
                first = false;
            }
        }
        return sb.toString();
    }

    /** 一行表格：| a | b | */
    private String renderRow(List<String> cells) {
        return "| " + String.join(" | ", cells) + " |\n";
    }

    /** 单元格文本：内部换行压成空格，否则表格行会被撑成多行 */
    private String cellText(XWPFTableCell cell) {
        String text = cell.getText();
        if (text == null) {
            return "";
        }
        return text.replaceAll("\\s*\\R\\s*", " ").strip();
    }
}
