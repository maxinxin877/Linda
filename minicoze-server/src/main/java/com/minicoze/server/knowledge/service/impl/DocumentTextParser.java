package com.minicoze.server.knowledge.service.impl;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.model.BusinessException;
import com.minicoze.server.knowledge.support.TextDecoder;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.hwpf.HWPFDocument;
import org.apache.poi.hwpf.extractor.WordExtractor;
import org.apache.poi.xwpf.extractor.XWPFWordExtractor;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.springframework.stereotype.Component;

/**
 * 文档解析器：PDFBox（pdf）、POI（docx / doc）、Markdown / 纯文本。
 *
 * <p>md/txt 的解码策略：先剥 UTF-8 BOM，再用严格 UTF-8 解码；解不出（乱码字节）时
 * 回退 GB18030。BOM 不剥的话，切片正文会带着 {@code U+FEFF} 参与向量化，
 * 既污染 embedding 又在展示时露出一个不可见字符。
 */
@Component
public class DocumentTextParser {

    public record ParsedText(String text, int pageCount) {
    }

    public ParsedText parse(byte[] bytes, String fileType) {
        String type = fileType == null ? "" : fileType.toLowerCase();
        return switch (type) {
            case "pdf" -> parsePdf(bytes);
            case "md", "txt" -> new ParsedText(TextDecoder.decode(bytes), 0);
            case "docx" -> new ParsedText(parseDocx(bytes), 0);
            case "doc" -> new ParsedText(parseDoc(bytes), 0);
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
}
