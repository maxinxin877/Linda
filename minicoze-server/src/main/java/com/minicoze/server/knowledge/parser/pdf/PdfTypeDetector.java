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
import org.apache.pdfbox.text.PDFTextStripper;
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

    public PdfProbe probe(byte[] bytes) {
        try (PDDocument document = Loader.loadPDF(bytes)) {
            int pages = document.getNumberOfPages();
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

    /** 统计替换字符与不可打印控制字符（不含常见空白） */
    long countGarbled(String text) {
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