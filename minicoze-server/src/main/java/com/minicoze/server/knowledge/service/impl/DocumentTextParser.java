package com.minicoze.server.knowledge.service.impl;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.model.BusinessException;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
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

    /** UTF-8 BOM：EF BB BF */
    private static final byte[] UTF8_BOM = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};

    public record ParsedText(String text, int pageCount) {
    }

    public ParsedText parse(byte[] bytes, String fileType) {
        String type = fileType == null ? "" : fileType.toLowerCase();
        return switch (type) {
            case "pdf" -> parsePdf(bytes);
            case "md", "txt" -> new ParsedText(decodeText(bytes), 0);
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

    /** 剥 BOM → 严格 UTF-8 → 失败回退 GB18030 */
    private String decodeText(byte[] bytes) {
        byte[] body = stripBom(bytes);
        try {
            return strictDecode(body, StandardCharsets.UTF_8);
        } catch (CharacterCodingException e) {
            try {
                return strictDecode(body, Charset.forName("GB18030"));
            } catch (CharacterCodingException fallback) {
                // 两种编码都不成立：按 UTF-8 宽松解码，交给上层看到乱码而不是丢内容
                return new String(body, StandardCharsets.UTF_8);
            }
        }
    }

    private byte[] stripBom(byte[] bytes) {
        if (bytes.length >= UTF8_BOM.length
                && bytes[0] == UTF8_BOM[0] && bytes[1] == UTF8_BOM[1] && bytes[2] == UTF8_BOM[2]) {
            byte[] body = new byte[bytes.length - UTF8_BOM.length];
            System.arraycopy(bytes, UTF8_BOM.length, body, 0, body.length);
            return body;
        }
        return bytes;
    }

    private String strictDecode(byte[] bytes, java.nio.charset.Charset charset)
            throws CharacterCodingException {
        CharsetDecoder decoder = charset.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        return decoder.decode(ByteBuffer.wrap(bytes)).toString();
    }
}
