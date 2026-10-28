package com.minicoze.server.knowledge.service.impl;

import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * 默认切片器：绝对字符窗口 500 / 重叠 50（冻结参数，一期不支持自定义策略）。
 * 空白切片丢弃，chunk_ord 按顺序递增。
 */
@Component
public class TextChunker {

    public static final int CHUNK_SIZE = 500;
    public static final int OVERLAP = 50;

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