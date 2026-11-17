-- 知识库切片过滤索引（B2：切片列表支持 keyword / enabled 服务端过滤）
--
-- 目的：
--   切片列表查询形如
--       WHERE document_id = ? AND deleted_at IS NULL
--         [AND content LIKE '%kw%'] [AND enabled = ?]
--       ORDER BY chunk_ord ASC
--   原来只有 idx_chunk_doc(document_id) 部分索引，「按启用状态筛」要回表逐行判断，
--   而且排序走 filesort。加 (document_id, enabled, chunk_ord) 后：
--   enabled 等值 + chunk_ord 升序可以走索引有序扫描，不需要额外排序。
--
-- 关于 keyword（内容关键词）：
--   content LIKE '%kw%' 是前后通配，B-tree 索引用不上 —— 这是刻意的取舍。
--   要让内容可检索得换 pg_trgm 倒排或向量方案，属于功能扩张，本期不做。
--
-- 关于并发建索引：
--   这里用普通 CREATE INDEX（事务内，失败自动回滚）。
--   存量 knowledge_chunk 达到十万行级时，应改为 CREATE INDEX CONCURRENTLY：
--   Flyway 10 会自动识别并放到非事务上下文执行，不需要额外配置；
--   但它失败不会回滚，会留下 INVALID 索引，需人工 DROP INDEX 后重跑。
--   选哪种以 scripts/db-migration-rehearsal.md 里实测的存量行数与锁等待为准。
--
-- idx_chunk_doc(document_id) 保留：不带 enabled 过滤时它更窄、更省。

CREATE INDEX IF NOT EXISTS idx_chunk_doc_enabled_ord
    ON knowledge_chunk (document_id, enabled, chunk_ord)
    WHERE deleted_at IS NULL;
