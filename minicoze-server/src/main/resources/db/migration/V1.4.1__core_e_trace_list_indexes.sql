-- =====================================================================
-- V1.4.1  核心 E 补充索引 —— 链路列表按会话 / Agent 筛选
-- 负责人：朱涛（涛哥）
--
-- 🔴 为什么不改 V1.4：该脚本已执行过，回头修改会导致 Flyway checksum 校验失败，
--    全队本地与他人的库都会启动报错。追加内容一律开新版本号。
--
-- GET /api/traces 原先只支持 status 筛选，而排障最常用的是「某个会话的链路」
-- 「某个 Agent 的链路」。agent_trace 是按 trace 流水增长、量级最大的表，
-- 没有索引会退化成全表扫。两个索引都是「等值列 + 时间倒序」，与
-- ORDER BY created_at DESC 对齐；列顺序反过来（created_at 在前）会让 PG
-- 走全索引扫再过滤，索引用不上。
--
-- 不加 user_id 作前导列：user_id 已有 idx_trace_user_time，且按会话筛时
-- conversation_id 区分度更高。user_id 仍留在 WHERE 做归属校验。
-- =====================================================================

CREATE INDEX IF NOT EXISTS idx_trace_conv_time
    ON agent_trace (conversation_id, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_trace_agent_time
    ON agent_trace (agent_id, created_at DESC);