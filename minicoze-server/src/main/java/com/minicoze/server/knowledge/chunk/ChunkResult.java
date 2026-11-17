package com.minicoze.server.knowledge.chunk;

/**
 * 切片结果。
 *
 * @param content   切片正文（含标题链前缀）
 * @param pageStart 起始页（PDF 才有），其它格式为 null
 * @param pageEnd   结束页（PDF 才有），其它格式为 null
 */
public record ChunkResult(String content, Integer pageStart, Integer pageEnd) {

    public ChunkResult {
        content = content == null ? "" : content;
    }
}
