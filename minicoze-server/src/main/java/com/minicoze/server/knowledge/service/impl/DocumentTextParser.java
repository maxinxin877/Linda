package com.minicoze.server.knowledge.service.impl;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.stereotype.Component;

/**
 * 一期解析器：PDFBox（pdf）、Markdown、纯文本。
 *
 * <p>doc/docx 可登记但解析时必然失败（error_stage=PARSING），二期补解析器后对同一 doc
 * 调 reparse 即可转 READY，无需改表/改接口。
 */
@Component
public class DocumentTextParser {

    public record ParsedText(String text, int pageCount) {
    }

    public ParsedText parse(byte[] bytes, String fileType) {
        String type = fileType == null ? "" : fileType.toLowerCase();
        return switch (type) {
            case "pdf" -> parsePdf(bytes);
            case "md", "txt" -> new ParsedText(new String(bytes, StandardCharsets.UTF_8), 0);
            case "doc", "docx" -> throw new BusinessException(ErrorCode.DOCUMENT_STATUS_ILLEGAL,
                    "暂不支持 " + type + " 格式解析（一期仅支持 pdf/md/txt），可待二期补充后重解析");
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
}