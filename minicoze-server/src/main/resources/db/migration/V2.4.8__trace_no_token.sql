-- 无 token 标记：本轮是否一个 token 都没产出。
--
-- 为什么需要这一列（docs/75 问题四）：
--   runtime 在没有产出任何 token 时，会把 ttftMs / firstReasoningMs 都兜底成
--   duration_ms（表示「一直没响应」）。于是 first_token_ms == duration_ms
--   有两种完全不同的解释：
--     - 单 token 回答：第一个字就是全文，正常
--     - 压根没出内容：模型只吐了被过滤的工具调用标记，是**质量问题**
--   只看两个时间戳无法区分这两种情况。
--
-- 实测（2026-11-18，290 条记录）：
--   first_token_ms == duration_ms 共 8 条，全部 completion_tokens > 0
--   —— 都是「有产出」，没有一条是真正的无 token。
--   也就是说本列上线前，这类问题**无法从数据里被发现**，这本身就是要补它的理由。
--
-- 为什么不用 metadata：那一列是全库 290 条都没用过的通用 jsonb 槽位，
--   往里塞专用标记会让它的语义变模糊，后续各方各塞各的，最终没人说得清里面有什么。
--
-- 默认 false 而不是 NULL：false 明确表示「有产出」，
-- 历史数据回填成 false 是安全的（那些记录确实都有 first_token_ms 或 duration_ms）。
ALTER TABLE agent_trace ADD COLUMN IF NOT EXISTS no_token BOOLEAN NOT NULL DEFAULT FALSE;

COMMENT ON COLUMN agent_trace.no_token IS
    '本轮是否一个 token 都没产出；true 时 first_token_ms 与 duration_ms 相等且无内容';
