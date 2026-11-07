-- =====================================================================
-- V1.4.3  工作台运行统计索引 —— agent_trace 按 user_id + started_at
-- 负责人：朱涛（涛哥）
--
-- 🔴 为什么不改 V1.4.1 / V1.4.2：这两个脚本已执行过，回头修改会让 Flyway
--    checksum 校验失败，全队本地与他人的库都会启动报错。追加内容一律开新版本号。
--
-- 🔴 版本号归属：V1.4.x 是核心 E（conversation）负责人的序列号段，
--    V1.8 已由他人分配，本脚本不得占用。
--
-- GET /api/traces/stats（工作台统计）按时间窗口聚合：
--     WHERE user_id = ? AND parent_trace_id IS NULL AND started_at >= ?
-- 现有 idx_trace_user_time 是 (user_id, created_at DESC)，时间列是 created_at，
-- 与这里过滤的 started_at 不是同一列 —— EXPLAIN 实测该条件落在 Filter 而不是
-- Index Cond，即先把该用户**全部历史**回表取出来再逐行筛掉窗口外的行。
-- 数据量小的时候看不出来，用户积累几年链路后每次打开工作台都要扫全量历史。
--
-- 加上本索引后，EXPLAIN 变为：
--     Index Cond: ((user_id = ?) AND (started_at >= ?))
-- 只剩 parent_trace_id 留在 Filter（它是顶层/子链路标记，区分度低，不值得进索引）。
--
-- 确认会用到本索引之前不需要回填 started_at：该列在 V1.4 建表时即为 NOT NULL，
-- 老数据都有值（V1.4.2 只调整了 conversation_id 的可空性，未动 started_at）。
-- =====================================================================

CREATE INDEX IF NOT EXISTS idx_trace_user_started
    ON agent_trace (user_id, started_at DESC);
