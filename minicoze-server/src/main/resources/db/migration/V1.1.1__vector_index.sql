-- =====================================================================
-- V1.1.1  核心 B —— pgvector 扩展 + 向量表 + HNSW 索引
-- 负责人：林陆川（追加脚本，V1.1.1 > V1.1，Flyway 按数值排序）
--
-- 🔴 运行镜像必须是 pgvector/pgvector:pg16（官方 postgres 镜像不含 vector 扩展）
-- 🔴 维度锁死 vector(1024)：一期只允许 embeddingDim=1024 的模型建库
-- =====================================================================

CREATE EXTENSION IF NOT EXISTS vector;

-- 2.4 chunk_vector 向量表（独立表，可整表重建；PK 即 chunk_id，天然去重）
CREATE TABLE IF NOT EXISTS chunk_vector (
    chunk_id   BIGINT    PRIMARY KEY,                                  -- = knowledge_chunk.id
    embedding  vector(1024) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- cosine 距离 HNSW；低选择率过滤场景需配合 hnsw.iterative_scan（pgvector >= 0.8）
CREATE INDEX IF NOT EXISTS idx_cv_hnsw ON chunk_vector USING hnsw (embedding vector_cosine_ops);