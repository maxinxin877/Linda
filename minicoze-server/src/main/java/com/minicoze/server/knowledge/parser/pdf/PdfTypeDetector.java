package com.minicoze.server.knowledge.parser.pdf;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.knowledge.parser.DocBlock;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * PDF 类型探测：一次 PDFBox 遍历，产出路由所需的全部事实。
 *
 * <p>探测规则与 Fast 策略的抽取完全一致（逐页、按坐标排序、按空行分段），
 * 这样 Fast 策略可以直接复用探测出的块，不会出现「探测和解析结果不一致」。
 *
 * <p>图片覆盖率用页资源里的 XObject 统计，不渲染页面、不做 OCR —— 探测必须是廉价的。
 */
@Component
public class PdfTypeDetector {

    /** 只统计这几类不可打印字符为「乱码」；换行/制表符不算 */
    private static final char REPLACEMENT = '\uFFFD';

    /** 单文档页数上限：超限在逐页抽取之前就拒绝，避免把页数炸弹完整解析一遍 */
    private final int maxPages;

    /** 测试/非 Spring 场景：使用默认阈值（500 页） */
    public PdfTypeDetector() {
        this(new PdfParseProperties());
    }

    @Autowired
    public PdfTypeDetector(PdfParseProperties properties) {
        this.maxPages = properties.getMaxPages();
    }

    public PdfProbe probe(byte[] bytes) {
        try (PDDocument document = Loader.loadPDF(bytes)) {
            int pages = document.getNumberOfPages();
            // 页数闸门前移：Loader 只读 xref/页树，不抽文本；先拒绝再逐页抽取
            if (pages > maxPages) {
                throw new BusinessException(ErrorCode.DOCUMENT_PARSE_FAILED,
                        "PDF 页数超过上限（" + pages + " > " + maxPages + "）");
            }
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);
            stripper.setLineSeparator("\n");
            stripper.setParagraphEnd("\n\n");

            List<DocBlock> blocks = new ArrayList<>();
            int imagePages = 0;
            long chars = 0L;
            long garbled = 0L;

            for (int page = 1; page <= pages; page++) {
                stripper.setStartPage(page);
                stripper.setEndPage(page);
                String pageText = stripper.getText(document);
                for (String segment : pageText.split("\n\\s*\n")) {
                    String text = segment.strip();
                    if (text.isEmpty()) {
                        continue;
                    }
                    blocks.add(DocBlock.paragraph(text, page));
                    chars += text.length();
                    garbled += countGarbled(text);
                }
                if (hasImage(document.getPage(page - 1))) {
                    imagePages++;
                }
            }

            double charsPerPage = pages == 0 ? 0D : (double) chars / pages;
            double imageCoverage = pages == 0 ? 0D : (double) imagePages / pages;
            double garbledRatio = chars == 0 ? 0D : (double) garbled / chars;
            return new PdfProbe(pages, blocks, charsPerPage, imageCoverage, garbledRatio);
        } catch (InvalidPasswordException e) {
            // 加密 PDF 与「文件损坏」是两种完全不同的处理动作，文案必须分开
            throw new BusinessException(ErrorCode.DOCUMENT_PARSE_FAILED,
                    "PDF 已加密，请先解除密码后再上传");
        } catch (IOException e) {
            throw new BusinessException(ErrorCode.DOCUMENT_PARSE_FAILED,
                    "PDF 解析失败：" + e.getMessage());
        }
    }

    /** 该页是否引用了图片 XObject（不渲染、不解码像素） */
    private boolean hasImage(PDPage page) {
        PDResources resources = page.getResources();
        if (resources == null) {
            return false;
        }
        for (COSName name : resources.getXObjectNames()) {
            // 只判断资源引用类型，不解码像素；PDFBox 3 的 isImageXObject 不抛检查异常
            if (resources.isImageXObject(name)) {
                return true;
            }
        }
        return false;
    }

    /** 统计替换字符与不可打印控制字符（不含常见空白）；质量门复用同一套口径 */
    static long countGarbled(String text) {
        long count = 0L;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == REPLACEMENT) {
                count++;
            } else if (c < 0x20 && c != '\n' && c != '\r' && c != '\t') {
                count++;
            } else if (c == 0x7F) {
                count++;
            }
        }
        return count;
    }
}