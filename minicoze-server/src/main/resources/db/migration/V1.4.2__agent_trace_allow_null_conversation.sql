-- =====================================================================
-- V1.4.2  核心 E 链路表调整 —— 外部 API / SDK 链路接入
-- 负责人：朱涛（涛哥）
--
-- 🔴 版本号说明：方案文档（docs/22 §3）最初写的是 V1.4.1，但该编号已被
--    V1.4.1__core_e_trace_list_indexes.sql 占用（同一负责人、更早提交）。
--    Flyway 版本号不可重复，故改用 V1.4.2。
--    不改 V1.4 / V1.4.1：都已执行过，回头修改会 checksum 校验失败，
--    全队本地库启动直接报错。
--
-- 🔴 本脚本只改一列 + 加一个索引，不动表结构其余部分。
-- =====================================================================


-- =====================================================================
-- 1) agent_trace.conversation_id 改可空
--
-- 背景：外部 API / SDK 链路（trace_source = 'SDK_API'）没有「会话」这个概念，
-- 调用方每次请求独立，不落 conversation / message 表（见 docs/22 §1.1）。
-- 该列原为 NOT NULL，会直接挡住外部链路的 agent_trace 写入。
--
-- 安全性：
--   - agent_trace 上没有引用 conversation_id 的 CHECK 约束，改列不触发约束重建；
--   - 主链路 WEB_UI 语义不变 —— ChatServiceImpl.prepare() 永远写非空 conversationId，
--     该代码一行不改；
--   - 已有索引 idx_trace_conv_time / idx_trace_user_time 不受影响
--     （PG 的 B-Tree 索引天然允许 NULL，改列的 NOT NULL 属性不重建索引）；
--   - user_id 保持 NOT NULL：外部链路必须拿到 userId（来源是核心 D 从 api_key
--     反查后放进 X-User-Id），不能用哨兵值兜底，否则按用户统计用量会串号。
--
-- ⚠️ 幂等：ALTER COLUMN ... DROP NOT NULL 本身在列已可空时重复执行不报错，
--    故无需 IF EXISTS 之类的额外包装。
-- =====================================================================

ALTER TABLE agent_trace ALTER COLUMN conversation_id DROP NOT NULL;


-- =====================================================================
-- 2) 链路来源筛选索引
--
-- 用途：区分 WEB_UI / SDK_API / API_DEBUG 三类来源做用量统计与排障
-- （核心 D 的 /usage 接口、E 的链路列表按来源筛选）。
--
-- 列顺序「等值列 + 时间倒序」：trace_source 是等值条件，created_at DESC 对齐
-- 「按时间倒序翻页」的 ORDER BY。反过来的话 PG 会走全索引扫再过滤，索引用不上。
--
-- ⚠️ 与已有索引的区分：
--   idx_trace_user_time   (user_id, created_at DESC)        —— 用户维度
--   idx_trace_conv_time   (conversation_id, created_at DESC) —— 会话维度
--   idx_trace_agent_time  (agent_id, created_at DESC)        —— Agent 维度
--   本索引是【平台级】统计：不限定用户/会话/Agent，只按来源看总量。
-- =====================================================================

CREATE INDEX IF NOT EXISTS idx_trace_source_time
    ON agent_trace (trace_source, created_at DESC);