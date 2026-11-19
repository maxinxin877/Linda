-- 检索按文档限额（E2）：防止单一文档独占 topK 名额，提升召回多样性
--
-- 全部 IF NOT EXISTS 幂等；只加可空列 → 回滚代码后旧代码仍可运行。
--
-- 语义：
--   NULL = 继承全局默认（@Value minicoze.knowledge.retrieve.per-doc-limit，默认 2）；
--   0    = 该库不做限额（与现状行为一致）；
--   1..50 = 每个文档最多占 N 条命中（N > topK 时不生效）。

ALTER TABLE knowledge_base ADD COLUMN IF NOT EXISTS max_hits_per_document INT NULL;

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'ck_kb_max_hits_per_document'
    ) THEN
        ALTER TABLE knowledge_base
            ADD CONSTRAINT ck_kb_max_hits_per_document
            CHECK (max_hits_per_document IS NULL
                   OR (max_hits_per_document >= 0 AND max_hits_per_document <= 50));
    END IF;
END $$;
