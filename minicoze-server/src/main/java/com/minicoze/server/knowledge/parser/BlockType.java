package com.minicoze.server.knowledge.parser;

/**
 * 块类型：决定切片时该块能不能被拆开。
 *
 * 原子块（{@link #TABLE} / {@link #CODE}）不跨块切断 —— 表格被拦腰截断后，
 * 半个表头配半个表体，embedding 出来的向量没有任何意义。
 */
public enum BlockType {

    /** 标题：作为上下文链的一环，本身不进正文 */
    HEADING,

    /** 普通段落：可按配置的边界切开 */
    PARAGRAPH,

    /** 表格：原子块 */
    TABLE,

    /** 代码块：原子块 */
    CODE
}
