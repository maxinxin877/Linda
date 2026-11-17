package com.minicoze.server.knowledge.parser;

import com.minicoze.server.common.document.TextDecoder;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * 纯文本提取器：解码后按空行分段。
 *
 * 解码复用 {@link TextDecoder}（剥 BOM → UTF-8 → GB18030 回退）：
 * BOM 不剥的话切片正文会带着 U+FEFF 参与向量化，既污染 embedding
 * 又在展示时露出一个不可见字符。
 */
@Component
public class TxtDocumentParser implements DocumentParser {

    @Override
    public boolean supports(String fileType) {
        return "txt".equals(fileType);
    }

    @Override
    public ParsedDocument parse(byte[] bytes, String fileType) {
        String text = TextDecoder.decode(bytes);
        List<DocBlock> blocks = new ArrayList<>();
        for (String segment : text.split("\n\\s*\n")) {
            String trimmed = segment.strip();
            if (!trimmed.isEmpty()) {
                blocks.add(DocBlock.paragraph(trimmed, null));
            }
        }
        return new ParsedDocument("txt", 0, blocks);
    }
}
