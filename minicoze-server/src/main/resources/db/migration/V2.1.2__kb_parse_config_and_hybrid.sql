-- 知识库「创建即配置」扩展：解析配置 + 表格双版本载体 + 混合检索 α
--
-- 全部 IF NOT EXISTS 幂等；只加可空列 → 回滚代码后旧代码仍可运行。
--
-- ⚠️ 不建 pg_trgm 扩展：实测 pg_trgm 对中文文档级检索无效（短查询 vs 长文档的
--    similarity 恒为 0，索引命中也是空结果），词法路改为 SQL ILIKE 预筛 +
--    Java bigram 打分，见 docs/superpowers/specs/2026-11-17-kb-create-as-config-center-design.md §4。

ALTER TABLE knowledge_base     ADD COLUMN IF NOT EXISTS parse_config JSONB NULL;
ALTER TABLE knowledge_document ADD COLUMN IF NOT EXISTS parse_config JSONB NULL;
ALTER TABLE knowledge_chunk    ADD COLUMN IF NOT EXISTS embed_content TEXT NULL;

ALTER TABLE knowledge_base     ADD COLUMN IF NOT EXISTS hybrid_alpha NUMERIC(3,2) NULL;
ALTER TABLE retrieve_trace     ADD COLUMN IF NOT EXISTS hybrid_alpha NUMERIC(3,2) NULL;
ALTER TABLE retrieve_trace     ADD COLUMN IF NOT EXISTS lexical_hits INT NULL;
ALTER TABLE retrieve_trace     ADD COLUMN IF NOT EXISTS vector_hits INT NULL;

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'ck_kb_hybrid_alpha'
    ) THEN
        ALTER TABLE knowledge_base
            ADD CONSTRAINT ck_kb_hybrid_alpha
            CHECK (hybrid_alpha IS NULL OR (hybrid_alpha >= 0 AND hybrid_alpha <= 1));
    END IF;
END $$;
