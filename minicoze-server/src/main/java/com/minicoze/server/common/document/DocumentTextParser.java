package com.minicoze.server.common.document;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.hwpf.HWPFDocument;
import org.apache.poi.hwpf.extractor.WordExtractor;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFShape;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.apache.poi.xslf.usermodel.XSLFTextShape;
import org.apache.poi.xssf.usermodel.XSSFCell;
import org.apache.poi.xssf.usermodel.XSSFRow;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.xwpf.extractor.XWPFWordExtractor;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.springframework.stereotype.Component;

/**
 * 文档解析器：PDFBox（pdf）、POI（docx / doc）、Markdown / 纯文本。
 *
 * <p>md/txt 的解码策略见 {@link TextDecoder}（BOM 剥离与 GB18030 回退）。
 */
@Component
public class DocumentTextParser {

    public record ParsedText(String text, int pageCount) {
    }

    public ParsedText parse(byte[] bytes, String fileType) {
        String type = fileType == null ? "" : fileType.toLowerCase();
        // 内容与扩展名不符时直接拒绝：否则改个后缀就能把二进制塞进索引，检索出来全是乱码
        FileSignatureValidator.validate(bytes, type);
        return switch (type) {
            case "pdf" -> parsePdf(bytes);
            // csv 与 md/txt 同一处理：CSV 没有表头语义，强行拼成表格反而会
            // 破坏原本结构；保留原文与分隔符，模型自己看得懂
            case "md", "txt", "csv" -> new ParsedText(TextDecoder.decode(bytes), 0);
            case "docx" -> new ParsedText(parseDocx(bytes), 0);
            case "doc" -> new ParsedText(parseDoc(bytes), 0);
            case "xlsx" -> new ParsedText(parseXlsx(bytes), 0);
            case "pptx" -> new ParsedText(parsePptx(bytes), 0);
            default -> throw new BusinessException(ErrorCode.PARAM_INVALID, "不支持的文件类型：" + fileType);
        };
    }

    private ParsedText parsePdf(byte[] bytes) {
        try (PDDocument document = Loader.loadPDF(bytes)) {
            String text = new PDFTextStripper().getText(document);
            return new ParsedText(text, document.getNumberOfPages());
        } catch (IOException e) {
            throw new BusinessException(ErrorCode.DOCUMENT_STATUS_ILLEGAL, "PDF 解析失败：" + e.getMessage());
        }
    }

    private String parseDocx(byte[] bytes) {
        try (XWPFDocument document = new XWPFDocument(new ByteArrayInputStream(bytes));
             XWPFWordExtractor extractor = new XWPFWordExtractor(document)) {
            return extractor.getText();
        } catch (IOException | RuntimeException e) {
            throw new BusinessException(ErrorCode.DOCUMENT_STATUS_ILLEGAL,
                    "docx 解析失败：" + e.getMessage());
        }
    }

    private String parseDoc(byte[] bytes) {
        try (HWPFDocument document = new HWPFDocument(new ByteArrayInputStream(bytes));
             WordExtractor extractor = new WordExtractor(document)) {
            return extractor.getText();
        } catch (IOException | RuntimeException e) {
            throw new BusinessException(ErrorCode.DOCUMENT_STATUS_ILLEGAL,
                    "doc 解析失败：" + e.getMessage());
        }
    }

    /**
     * xlsx 转文本。
     *
     * 为什么不直接拼单元格：直接拼会得到一串无意义的数字，模型无法判断
     * 哪一行是表头、哪一列是什么。所以每个 sheet 单独分块、首行当表头、
     * 数据行**带行号**输出 —— 行号让模型能准确引用位置（「第 12 行」），
     * 也便于它回答「第三行是多少」这类问题。
     *
     * 不做公式求值、不做数字格式化：用户看到什么就给他什么，避免与原文不符。
     */
    private String parseXlsx(byte[] bytes) {
        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            StringBuilder sb = new StringBuilder();
            DataFormatter formatter = new DataFormatter();
            for (int s = 0; s < workbook.getNumberOfSheets(); s++) {
                XSSFSheet sheet = workbook.getSheetAt(s);
                if (sb.length() > 0) {
                    sb.append('\n');
                }
                sb.append("[工作表: ").append(sheet.getSheetName()).append("]\n");

                int lastRow = sheet.getLastRowNum();
                int headerRowIndex = -1;

                // 表头：取第一个非空行，单独输出且不带行号 —— 避免与「第1行」混淆
                for (int r = 0; r <= lastRow; r++) {
                    String line = rowToLine(sheet.getRow(r), formatter);
                    if (!line.isBlank()) {
                        headerRowIndex = r;
                        sb.append("表头: ").append(line).append('\n');
                        break;
                    }
                }

                int dataStart = headerRowIndex < 0 ? 0 : headerRowIndex + 1;
                int dataRowNo = 0;
                for (int r = dataStart; r <= lastRow; r++) {
                    String line = rowToLine(sheet.getRow(r), formatter);
                    if (line.isBlank()) {
                        continue;
                    }
                    dataRowNo++;
                    sb.append("第").append(dataRowNo).append("行: ").append(line).append('\n');
                }
                if (dataRowNo == 0) {
                    sb.append("(该工作表无可读数据)\n");
                }
            }
            return sb.toString();
        } catch (IOException | RuntimeException e) {
            throw new BusinessException(ErrorCode.DOCUMENT_STATUS_ILLEGAL,
                    "xlsx 解析失败：" + e.getMessage());
        }
    }

    /** 一行转成 `a | b | c`；空单元格留空占位以保持列对齐。 */
    private String rowToLine(XSSFRow row, DataFormatter formatter) {
        if (row == null) {
            return "";
        }
        StringBuilder line = new StringBuilder();
        for (int c = 0; c < row.getLastCellNum(); c++) {
            if (c > 0) {
                line.append(" | ");
            }
            XSSFCell cell = row.getCell(c);
            if (cell != null) {
                // DataFormatter 按单元格显示格式转字符串，日期/百分比不会变成序列号
                line.append(formatter.formatCellValue(cell).trim());
            }
        }
        return line.toString();
    }

    /**
     * pptx 转文本。
     *
     * 按 slide 顺序，每页先标题再其余文本。不做位置排序（按坐标重排更接近
     * 人眼阅读顺序，但实现复杂且文本框重叠时不可靠），POI 返回的顺序
     * 对绝大多数业务 PPT 已经够用。
     */
    private String parsePptx(byte[] bytes) {
        try (XMLSlideShow slideShow = new XMLSlideShow(new ByteArrayInputStream(bytes))) {
            StringBuilder sb = new StringBuilder();
            int index = 1;
            for (XSLFSlide slide : slideShow.getSlides()) {
                if (index > 1) {
                    sb.append('\n');
                }
                sb.append("[幻灯片 ").append(index).append("]\n");
                String title = slide.getTitle() == null ? "" : slide.getTitle().strip();
                if (!title.isEmpty()) {
                    sb.append("标题: ").append(title).append('\n');
                }
                for (XSLFShape shape : slide.getShapes()) {
                    if (!(shape instanceof XSLFTextShape textShape)) {
                        continue;
                    }
                    String text = textShape.getText() == null ? "" : textShape.getText().strip();
                    // 标题已在上面单独输出，避免重复
                    if (text.isEmpty() || text.equals(title)) {
                        continue;
                    }
                    for (String line : text.split("\\R")) {
                        if (!line.isBlank()) {
                            sb.append("- ").append(line.trim()).append('\n');
                        }
                    }
                }
                index++;
            }
            return sb.toString();
        } catch (IOException | RuntimeException e) {
            throw new BusinessException(ErrorCode.DOCUMENT_STATUS_ILLEGAL,
                    "pptx 解析失败：" + e.getMessage());
        }
    }
}
