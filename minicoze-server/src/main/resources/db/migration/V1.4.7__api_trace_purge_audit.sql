-- V1.4.7__api_trace_purge_audit.sql
-- 模块：核心 E 对话（链路追踪）
-- 说明：外部 SDK/API 链路保留期清理的审计表

-- 为什么单独建审计表而不是复用 conversation_purge_log
-- 那张表记的是「会话」的清理（会话 id、消息数），而这里删的是「链路」，
-- 两者维度不同：SDK 链路本来就没有会话（conversation_id 恒为 NULL）。
-- 硬塞进同一张表会让字段大面积为 NULL，读的时候还要靠分支判断，反而更难维护。
--
-- 为什么必须留审计
-- 链路一旦物理删除就查不到了。至少要把「删了哪些 traceId、属于谁、涉及多少条
-- 下钻记录」落在库里，否则事后无法回答「我上周调 SDK 的那些记录去哪了」。
-- 和会话清理同理：只记 id 与计数，不记内容 —— 内容已经删了，再留一份等于没删。
CREATE TABLE IF NOT EXISTS api_trace_purge_log (
    id BIGINT PRIMARY KEY,
    trace_id VARCHAR(32) NOT NULL,
    owner_user_id BIGINT NOT NULL,
    agent_id BIGINT NOT NULL,
    trace_source VARCHAR(16) NOT NULL,
    plugin_invocation_count INTEGER NOT NULL DEFAULT 0,
    retrieve_trace_count INTEGER NOT NULL DEFAULT 0,
    workflow_run_count INTEGER NOT NULL DEFAULT 0,
    api_call_log_count INTEGER NOT NULL DEFAULT 0,
    started_at TIMESTAMP,
    purged_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

COMMENT ON TABLE api_trace_purge_log IS
    '外部链路保留期清理审计：记录被删链路的归属与下钻记录数，不含任何对话内容';
COMMENT ON COLUMN api_trace_purge_log.trace_source IS
    '链路来源。当前清理任务只处理 SDK_API；留字段是为了将来允许按来源配置不同的保留期';
COMMENT ON COLUMN api_trace_purge_log.started_at IS
    '链路开始时间（来自 agent_trace.started_at），用于核对保留期是否被遵守';

CREATE INDEX IF NOT EXISTS idx_api_trace_purge_log_time
    ON api_trace_purge_log (purged_at DESC);

-- 到期扫描索引。
-- 现有 idx_trace_source_time 是 (trace_source, created_at DESC) 的全量索引，
-- 清理只需要「SDK_API 且已结束且早于阈值」这一小部分，用部分索引让扫描停在候选集上。
-- 排除 RUNNING：还在跑的链路可能随时被内部回调反查身份，删掉会让回调报「traceId 不存在」。
CREATE INDEX IF NOT EXISTS idx_trace_sdk_purge_due
    ON agent_trace (started_at)
    WHERE trace_source = 'SDK_API' AND status <> 'RUNNING';
