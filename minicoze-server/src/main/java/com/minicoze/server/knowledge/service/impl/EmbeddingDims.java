package com.minicoze.server.knowledge.service.impl;

import java.util.List;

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

    /**
     * 已建 HNSW 索引的维度档位。
     *
     * <p>只有这些维度能在 chunk_vector 上命中 ANN 索引 —— 索引是建在表达式
     * {@code ((embedding::vector(N)) vector_cosine_ops)} 上的部分索引，
     * 表达式里的 N 必须与检索 SQL 完全一致，否则索引不命中、退化为全表顺序扫描。
     *
     * <p>对应的迁移脚本：{@code V1.11__add_embedding_dims_and_variable_dim_indexes.sql}。
     * 新增档位时必须同步加一条同款索引，否则不能放进这个列表。
     *
     * <p>⚠️ 2048 不在列表内：pgvector 的 HNSW 索引硬上限是 2000 维。
     */
    public static final List<Integer> INDEXED_DIMS = List.of(256, 512, 1024, 1536);

    private EmbeddingDims() {
    }

    public static boolean isValid(Integer dim) {
        return dim != null && dim >= MIN_DIM && dim <= MAX_DIM;
    }

    /** 该维度是否已建 ANN 索引（没有索引的维度只能用顺序扫描，不适合开放给用户选） */
    public static boolean hasAnnIndex(Integer dim) {
        return dim != null && INDEXED_DIMS.contains(dim);
    }
}
