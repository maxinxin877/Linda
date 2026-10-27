package com.minicoze.server.knowledge.service.impl;

/**
 * 向量维度的取值范围（建库校验与检索 SQL 共用同一口径）。
 *
 * <p>上限取 2000：pgvector 的向量存储上限是 16000 维，但 HNSW/IVFFlat 索引只支持到
 * 2000 维 —— 取 2000 可以保证任何被允许的维度都能建 ANN 索引，不出现「能建库但只能
 * 顺序扫描」的中间态。
 */
public final class EmbeddingDims {

    /** 最小维度 */
    public static final int MIN_DIM = 1;

    /** 最大维度（受 HNSW 索引上限约束） */
    public static final int MAX_DIM = 2000;

    private EmbeddingDims() {
    }

    public static boolean isValid(Integer dim) {
        return dim != null && dim >= MIN_DIM && dim <= MAX_DIM;
    }
}
