-- ============================================================================
-- V1.11: 向量维度可选 + 模型支持的维度档位
--
-- 背景：
--   之前 knowledge_base.embedding_dim 完全继承 model_config.embedding_dim，
--   建库页只能只读展示维度。实测百炼 text-embedding-v4 支持 dimensions 参数，
--   256/512/1024/1536 等档位都真实生效（返回维度严格对应）。
--
--   要让用户在建库时选维度，需要两件事：
--   1) model_config 记录「这个模型支持哪些维度档位」；
--   2) chunk_vector 上为每个可选维度建 HNSW 部分索引。
--
-- 为什么必须建索引：
--   检索 SQL 用 embedding 转成 vector(dim) 做距离计算，pgvector 的 ANN 索引
--   建在表达式上。若索引表达式与查询表达式不一致（例如索引是 vector(1024)
--   而查询是 vector(512)），会退化成顺序扫描 —— 全表扫向量，库一大就崩。
--   所以「允许的维度」必须与「建了索引的维度」严格一致。
--
-- 覆盖的维度档位（<= EmbeddingDims.MAX_DIM=2000，且 pgvector HNSW 上限 2000）：
--   256 / 512 / 1024 / 1536
--   ⚠️ 不能超过 2000：pgvector 的 HNSW 索引硬上限是 2000 维，
--      建 2048 会直接报 'column cannot have more than 2000 dimensions for hnsw index'。
--   1024 是存量在用维度（idx_cv_hnsw_d1024 已存在），此处用 IF NOT EXISTS 幂等。
-- ============================================================================

-- 1) model_config 增加「支持的维度档位」列
--    存 CSV 文本（如 '256,512,1024,1536'），为空表示只支持 embedding_dim 这一档。
--    用 text 而不是 int[]：跨版本 SQL 编辑更省事，且读取侧只需 split。
ALTER TABLE model_config
    ADD COLUMN IF NOT EXISTS embedding_dims VARCHAR(255);

COMMENT ON COLUMN model_config.embedding_dims IS
    '该 embedding 模型支持的向量维度档位（CSV，如 256,512,1024,1536）；为空表示仅支持 embedding_dim';

-- 2) 为存量百炼配置补齐已知支持的档位
--    text-embedding-v4 是当前唯一在用的 embedding 模型（qwen provider）。
--    只更新明确已实测通过的模型，不动 mock（mock 是确定性桩，不支持可变维度）。
UPDATE model_config
SET embedding_dims = '256,512,1024,1536'
WHERE model_type = 'embedding'
  AND provider_code = 'qwen'
  AND (embedding_dims IS NULL OR embedding_dims = '')
  AND deleted_at IS NULL;

-- 3) 为可选维度补建 HNSW 索引
--    表达式形式必须与检索 SQL 的 embedding 转成 vector(dim) 完全一致，
--    否则 ANN 索引不生效，退化为顺序扫描。
CREATE INDEX IF NOT EXISTS idx_cv_hnsw_d256
    ON chunk_vector USING hnsw ((embedding::vector(256)) vector_cosine_ops) WHERE dim = 256;

CREATE INDEX IF NOT EXISTS idx_cv_hnsw_d512
    ON chunk_vector USING hnsw ((embedding::vector(512)) vector_cosine_ops) WHERE dim = 512;

CREATE INDEX IF NOT EXISTS idx_cv_hnsw_d1024
    ON chunk_vector USING hnsw ((embedding::vector(1024)) vector_cosine_ops) WHERE dim = 1024;

CREATE INDEX IF NOT EXISTS idx_cv_hnsw_d1536
    ON chunk_vector USING hnsw ((embedding::vector(1536)) vector_cosine_ops) WHERE dim = 1536;
