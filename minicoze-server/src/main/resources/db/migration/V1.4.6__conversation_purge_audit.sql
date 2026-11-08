-- V1.4.6__conversation_purge_audit.sql
-- 模块：核心 E 对话
-- 说明：清理动作留痕，便于事后核查「哪些会话被删了、删掉了多少消息」

-- 为什么单独建审计表而不是只打日志
-- 日志会被轮转、按天切分，事后想回答「上周那批清理删了哪些会话」
-- 只能翻一堆日志文件。会话与会话消息一旦物理删除就无法恢复，
-- 至少要把「删了哪些 id、涉及多少条消息、对应多少次链路」落到库里。
--
-- 这里刻意只记 id 与计数，不记内容：
-- 内容已经删了，留一份就等于没删。
CREATE TABLE IF NOT EXISTS conversation_purge_log (
    id BIGINT PRIMARY KEY,
    conversation_id BIGINT NOT NULL,
    owner_user_id BIGINT NOT NULL,
    agent_id BIGINT NOT NULL,
    message_count INTEGER NOT NULL DEFAULT 0,
    trace_count INTEGER NOT NULL DEFAULT 0,
    deleted_at TIMESTAMP NOT NULL,
    purged_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

COMMENT ON TABLE conversation_purge_log IS
    '会话物理清理审计：记录被删会话的归属、消息数、链路数。不含任何对话内容';
COMMENT ON COLUMN conversation_purge_log.message_count IS
    '随会话一起删除的消息条数';
COMMENT ON COLUMN conversation_purge_log.trace_count IS
    '该会话关联的链路条数。链路本身不删，这里只是记录删除时的数量，便于核对';
COMMENT ON COLUMN conversation_purge_log.deleted_at IS
    '会话进入回收站的时间（来自 conversation.deleted_at），用于核对保留期是否被遵守';

CREATE INDEX IF NOT EXISTS idx_purge_log_time
    ON conversation_purge_log (purged_at DESC);
