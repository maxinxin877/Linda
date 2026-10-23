-- 建唯一索引前先清理历史重复行。
-- 旧的「先查再插」存在 TOCTOU 竞态，库里可能已经有同库同 file_hash 的多行有效数据，
-- 直接 CREATE UNIQUE INDEX 会失败，Flyway 迁移随之失败、整个服务起不来。
-- 这里只做软删（不物理删数据），保留每组 id 最小的老行，其余标记为已删除。
WITH ranked AS (
    SELECT id,
           ROW_NUMBER() OVER (PARTITION BY kb_id, file_hash ORDER BY id ASC) AS rn
    FROM knowledge_document
    WHERE deleted_at IS NULL AND file_hash IS NOT NULL
)
UPDATE knowledge_document d
SET deleted_at = CURRENT_TIMESTAMP,
    updated_at = CURRENT_TIMESTAMP,
    deleted_by = COALESCE(d.created_by, d.deleted_by)
FROM ranked r
WHERE d.id = r.id
  AND r.rn > 1;

-- 同库同 file_hash 唯一：并发登记同文件时由数据库兜底，服务层转 44005 幂等返回
-- （idx_doc_hash 只是普通索引，无法挡住并发插入）
CREATE UNIQUE INDEX IF NOT EXISTS uq_doc_kb_hash_active
    ON knowledge_document (kb_id, file_hash)
    WHERE deleted_at IS NULL AND file_hash IS NOT NULL;
