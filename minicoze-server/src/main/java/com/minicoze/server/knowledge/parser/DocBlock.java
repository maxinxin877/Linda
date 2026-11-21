package com.minicoze.server.knowledge.parser;

import java.util.Objects;

/**
 * 文档块：解析层与切片层之间的唯一契约。
 *
 * 解析层把 pdf / docx / md / txt / doc 统一成块序列，切片层只认块，
 * 不再关心原始格式 —— 这是「三种格式共用一套切片算法」的前提。
 *
 * @param type  块类型
 * @param text  块文本；表格已渲染成 markdown 行（`| a | b |`），不再保留二维结构
 * @param level 标题层级（1-6），非标题为 0
 * @param page  起始页（1-based，PDF 才有），其它格式为 null
 */
public record DocBlock(BlockType type, String text, int level, Integer page) {

    public DocBlock {
        Objects.requireNonNull(type, "块类型不能为空");
        text = text == null ? "" : text;
    }

    /** 标题块 */
    public static DocBlock heading(String text, int level, Integer page) {
        return new DocBlock(BlockType.HEADING, text, level, page);
    }

    /** 段落块 */
    public static DocBlock paragraph(String text, Integer page) {
        return new DocBlock(BlockType.PARAGRAPH, text, 0, page);
    }

    /** 表格块（text 已是渲染好的 markdown 行） */
    public static DocBlock table(String text, Integer page) {
        return new DocBlock(BlockType.TABLE, text, 0, page);
    }

    /** 代码块 */
    public static DocBlock code(String text, Integer page) {
        return new DocBlock(BlockType.CODE, text, 0, page);
    }

    /** 原子块：表格与代码块不跨块切断 */
    public boolean isAtomic() {
        return type == BlockType.TABLE || type == BlockType.CODE;
    }

    /** 标题块 */
    public boolean isHeading() {
        return type == BlockType.HEADING;
    }
}
