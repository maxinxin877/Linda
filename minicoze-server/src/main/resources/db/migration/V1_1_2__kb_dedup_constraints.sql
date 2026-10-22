-- 同库同 file_hash 唯一：并发登记同文件时由数据库兜底，服务层转 44005 幂等返回
-- （idx_doc_hash 只是普通索引，无法挡住并发插入）
CREATE UNIQUE INDEX IF NOT EXISTS uq_doc_kb_hash_active
    ON knowledge_document (kb_id, file_hash)
    WHERE deleted_at IS NULL AND file_hash IS NOT NULL;
