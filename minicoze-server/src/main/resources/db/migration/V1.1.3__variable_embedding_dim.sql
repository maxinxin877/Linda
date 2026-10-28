-- =====================================================================
-- V1.1.3  核心 B —— 放开向量维度限制（1024 → 任意 1..2000 维）
-- 负责人：林陆川（追加脚本，V1.1.3 > V1.1.2，Flyway 按数值排序）
--
-- 背景：一期把维度写死成 1024（Java 侧 LOCKED_DIM + DDL vector(1024)），
--      模型管理侧出现 1536 维模型后建库被拒（40000）。
--
-- 🔴 已执行脚本禁止修改（Flyway checksum 校验），本脚本只做「加列 + 改类型 + 换索引」。
--
-- 🔴 为什么必须带 dim 列：
--      pgvector 的 HNSW/IVFFlat 索引列只能容纳**一种维度**，
--      不限维度的 vector 列上直接建索引会报 "column does not have dimensions"；
--      混合维度直接比较会报 "different vector dimensions 1536 and 1024"。
--      所以：① 用 dim 列标记每行的维度；② 检索 SQL 强制按 dim 过滤；
--      ③ ANN 索引建在**表达式** ((embedding::vector(N))) 上，并按 dim 做成部分索引。
-- =====================================================================

-- 1) 向量列放开维度约束（存量 1024 维数据不受影响）
ALTER TABLE chunk_vector ALTER COLUMN embedding TYPE vector;

-- 2) 记录维度：新增写入时填充，存量行用 vector_dims() 回填
ALTER TABLE chunk_vector ADD COLUMN dim INT NOT NULL DEFAULT 0;
UPDATE chunk_vector SET dim = vector_dims(embedding);

-- 3) 旧的固定维度 HNSW 索引必须删掉：它绑定了 1024 维，无法容纳其它维度
DROP INDEX IF EXISTS idx_cv_hnsw;

-- 4) 按维度的表达式部分索引：1024 是存量数据的维度，必须保住 ANN 性能。
--    其它维度默认走顺序扫描（功能正确、性能下降）；
--    需要 ANN 时按同样语句补一条迁移即可，例如 1536：
--      CREATE INDEX idx_cv_hnsw_d1536 ON chunk_vector
--          USING hnsw ((embedding::vector(1536)) vector_cosine_ops) WHERE dim = 1536;
CREATE INDEX IF NOT EXISTS idx_cv_hnsw_d1024 ON chunk_vector
    USING hnsw ((embedding::vector(1024)) vector_cosine_ops) WHERE dim = 1024;

-- 5) 知识库维度护栏：pgvector 存储上限 16000 维，但 HNSW 索引只支持到 2000 维，
--    取 2000 保证任何允许的维度都能建 ANN 索引
ALTER TABLE knowledge_base DROP CONSTRAINT IF EXISTS ck_kb_dim;
ALTER TABLE knowledge_base ADD CONSTRAINT ck_kb_dim CHECK (embedding_dim > 0 AND embedding_dim <= 2000);
