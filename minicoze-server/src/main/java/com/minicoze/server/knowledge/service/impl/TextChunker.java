package com.minicoze.server.knowledge.service.impl;

import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * 默认切片器：绝对字符窗口 500 / 重叠 50（冻结参数，一期不支持自定义策略）。
 * 空白切片丢弃，chunk_ord 按顺序递增。
 *
 * <p>md 例外：走 {@link MarkdownChunker} 的结构感知切片，否则代码块会被拦腰截断。
 */
@Component
public class TextChunker {

    public static final int CHUNK_SIZE = 500;
    public static final int OVERLAP = 50;

    private final MarkdownChunker markdownChunker;

    public TextChunker(MarkdownChunker markdownChunker) {
        this.markdownChunker = markdownChunker;
    }

    /** 按文件类型切片：md 走结构感知，其余走字符窗口 */
    public List<String> chunk(String text, String fileType) {
        if ("md".equalsIgnoreCase(fileType)) {
            return markdownChunker.chunk(text);
        }
        return chunk(text);
    }

    public List<String> chunk(String text) {
        List<String> chunks = new ArrayList<>();
        if (text == null) {
            return chunks;
        }
        int length = text.length();
        int start = 0;
        while (start < length) {
            int end = Math.min(start + CHUNK_SIZE, length);
            String piece = text.substring(start, end);
            if (!piece.isBlank()) {
                chunks.add(piece);
            }
            if (end >= length) {
                break;
            }
            start = end - OVERLAP;
        }
        return chunks;
    }
}