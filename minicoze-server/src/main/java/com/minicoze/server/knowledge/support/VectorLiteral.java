package com.minicoze.server.knowledge.support;

/**
 * pgvector 字面量拼装。
 *
 * pgvector 没有现成的 JDBC 类型映射，向量只能以字符串 {@code [v1,v2,...]} 传入，
 * 由 SQL 侧 {@code CAST(... AS vector)} 转换。三处写入路径（索引 Job / 切片写 / 重建索引）
 * 必须拼出完全一样的字面量格式，否则同一份数据会出现多种写法，排查时无从下手。
 */
public final class VectorLiteral {

    private VectorLiteral() {
    }

    /** 向量数组 → pgvector 字面量：[v1,v2,...] */
    public static String of(float[] vector) {
        StringBuilder sb = new StringBuilder(vector.length * 8 + 2);
        sb.append('[');
        for (int i = 0; i < vector.length; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(vector[i]);
        }
        return sb.append(']').toString();
    }
}
