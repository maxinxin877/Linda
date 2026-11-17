package com.minicoze.server.knowledge.chunk;

/**
 * 切片边界：决定在哪儿下刀。
 *
 * 「不切碎句子/表格」这件事就落在这一个枚举上。
 */
public enum ChunkBoundary {

    /** 硬切：按字符数切，不管落在哪儿（历史 default 档的行为） */
    CHAR,

    /** 句子边界：优先在句末标点后切，没有标点时回退到换行 */
    SENTENCE,

    /** 段落边界：只在块边界切；块本身超长时按行切，仍超长才硬切 */
    PARAGRAPH
}
