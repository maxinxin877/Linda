-- 工作流运行记录保留期清理用的索引。
--
-- 为什么需要：清理任务按 started_at 扫「到期」记录，已有的
-- idx_workflow_run_start 是 (workflow_id, started_at)，首列不是时间，
-- 按 started_at 过滤用不上它，数据量上来后会退化成全表扫。
--
-- 为什么用部分索引：清理只看已结束的记录（running 的记录由任务里的
-- 兜底期限单独处理，数量极少），把 running 排除掉索引更小、更常用。
--
-- 幂等：IF NOT EXISTS，重复执行不报错。

CREATE INDEX IF NOT EXISTS idx_workflow_run_purge
    ON workflow_run (started_at)
    WHERE status <> 'running';
