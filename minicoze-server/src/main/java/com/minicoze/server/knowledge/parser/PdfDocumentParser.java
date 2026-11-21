package com.minicoze.server.knowledge.parser;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.stereotype.Component;

/**
 * PDF 提取器：PDFBox → 块序列（逐页）。
 *
 * 逐页取文本（{@code setStartPage/setEndPage}），页码因此天然落在块上，
 * 检索命中时能回答「这段来自第几页」。
 *
 * {@code setSortByPosition(true)} 按坐标排序：默认的内容流顺序在多栏排版里会把
 * 左栏和右栏的行交错，读出来是乱的。但它不是真正的版面分析 —— 栏检测与表格列结构
 * 本期不做（错列率比收益高）。
 *
 * 扫描件（无文本层）不静默产出空结果，而是报 44018：否则用户只看到
 * 「解析结果为空，无可索引内容」，根本不知道是拍成了图片。
 */
@Component
public class PdfDocumentParser implements DocumentParser {

    @Override
    public boolean supports(String fileType) {
        return "pdf".equals(fileType);
    }

    @Override
    public ParsedDocument parse(byte[] bytes, String fileType) {
        try (PDDocument document = Loader.loadPDF(bytes)) {
            int pageCount = document.getNumberOfPages();
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);
            stripper.setLineSeparator("\n");
            stripper.setParagraphEnd("\n\n");

            List<DocBlock> blocks = new ArrayList<>();
            for (int page = 1; page <= pageCount; page++) {
                stripper.setStartPage(page);
                stripper.setEndPage(page);
                String pageText = stripper.getText(document);
                for (String segment : pageText.split("\n\\s*\n")) {
                    String text = segment.strip();
                    if (!text.isEmpty()) {
                        blocks.add(DocBlock.paragraph(text, page));
                    }
                }
            }
            if (blocks.isEmpty() && pageCount > 0) {
                // 有页但抽不出字 = 没有文本层（扫描件）。
                // 0 页的空文件不是扫描件，不该报同一个错
                throw new BusinessException(ErrorCode.DOCUMENT_NO_TEXT_LAYER,
                        "PDF 无文本层（可能是扫描件），请上传可复制文本的版本");
            }
            return new ParsedDocument("pdf", pageCount, blocks);
        } catch (BusinessException e) {
            throw e;
        } catch (IOException e) {
            throw new BusinessException(ErrorCode.DOCUMENT_PARSE_FAILED,
                    "PDF 解析失败：" + e.getMessage());
        }
    }
}
