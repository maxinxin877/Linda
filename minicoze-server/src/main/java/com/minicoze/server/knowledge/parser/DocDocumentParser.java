package com.minicoze.server.knowledge.parser;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.apache.poi.hwpf.HWPFDocument;
import org.apache.poi.hwpf.usermodel.Paragraph;
import org.apache.poi.hwpf.usermodel.Range;
import org.springframework.stereotype.Component;

/**
 * DOC（Word 97-2003）提取器：HWPF → 块序列。
 *
 * 老格式的标题样式判定不可靠（样式表与中文本地化在不同版本里差异大），
 * 所以只出段落，不猜标题层级 —— 猜错会把正文当成标题，标题链就全乱了。
 *
 * HWPF 的正文里混着单元格标记（{@code U+0007}）与 {@code \r}，必须清掉，
 * 否则切出来的正文里全是不可见控制符。
 */
@Component
public class DocDocumentParser implements DocumentParser {

    /** HWPF 的单元格结束标记 */
    private static final char CELL_MARK = '\u0007';

    @Override
    public boolean supports(String fileType) {
        return "doc".equals(fileType);
    }

    @Override
    public ParsedDocument parse(byte[] bytes, String fileType) {
        List<DocBlock> blocks = new ArrayList<>();
        try (HWPFDocument document = new HWPFDocument(new ByteArrayInputStream(bytes))) {
            Range range = document.getRange();
            for (int i = 0; i < range.numParagraphs(); i++) {
                Paragraph paragraph = range.getParagraph(i);
                String text = sanitize(paragraph.text());
                if (!text.isBlank()) {
                    blocks.add(DocBlock.paragraph(text.strip(), null));
                }
            }
            return new ParsedDocument("doc", 0, blocks);
        } catch (IOException | RuntimeException e) {
            throw new BusinessException(ErrorCode.DOCUMENT_PARSE_FAILED,
                    "doc 解析失败：" + e.getMessage());
        }
    }

    /** 清掉控制符：单元格标记换成空格，回车换成换行 */
    private String sanitize(String text) {
        if (text == null) {
            return "";
        }
        return text.replace(CELL_MARK, ' ').replace('\r', '\n');
    }
}
