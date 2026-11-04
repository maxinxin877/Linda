-- idx_workflow_list 在 V1.2.3 与 V1.2.4 里各建了一次，两边定义不同：
--   V1.2.3 先执行，建的是 (updated_at DESC)
--   V1.2.4 后执行，想要 (updated_at DESC, id DESC)，但 CREATE INDEX IF NOT EXISTS
--          撞上同名索引直接静默跳过
-- 结果：排序键里的 id DESC 从未生效，压测里「列表接口优化」等于没做。
-- 索引名冲突没法靠 IF NOT EXISTS 纠正，只能先删后建；DROP 是幂等的，重复执行安全。
DROP INDEX IF EXISTS idx_workflow_list;

CREATE INDEX IF NOT EXISTS idx_workflow_list
    ON workflow (updated_at DESC, id DESC)
    WHERE deleted_at IS NULL;