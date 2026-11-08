-- V1.4.5__conversation_recycle_bin.sql
-- 模块：核心 E 对话
-- 说明：会话删除改为回收站语义，补充 deleted_by 与保留期到期标记

-- 为什么需要 deleted_by
-- 原来只有 deleted_at，只知道「什么时候删的」，不知道「谁删的」。
-- 回收站要展示删除人、审计要回答「谁在什么时候把这段对话移除了」，
-- 只有一个时间戳答不了。会话本身归属单一用户，但多端登录或将来协作场景
-- 仍会出现「不是本人删的」的情况，所以留这个字段。
ALTER TABLE conversation
    ADD COLUMN IF NOT EXISTS deleted_by BIGINT;

-- 这两列不删：purge 只处理 deleted_at 超过保留期的行，
-- 加标记是为了两段式清理——先打标观察，满缓冲期才物理删除。
ALTER TABLE conversation
    ADD COLUMN IF NOT EXISTS purge_scheduled_at TIMESTAMP;

COMMENT ON COLUMN conversation.deleted_at IS
    '进入回收站的时间；NULL 表示未删除。超过保留期后由清理任务物理删除';
COMMENT ON COLUMN conversation.deleted_by IS
    '执行删除的用户 id，回收站展示与审计用';
COMMENT ON COLUMN conversation.purge_scheduled_at IS
    '判定到期、进入清理候选的时间；NULL 表示未进入候选。满缓冲期后才真正删除，留人工介入窗口';

-- 回收站列表：按 user_id 过滤且 deleted_at 非空，按删除时间倒序
CREATE INDEX IF NOT EXISTS idx_conv_recycle_bin
    ON conversation (user_id, deleted_at DESC)
    WHERE deleted_at IS NOT NULL;

-- 到期扫描：清理任务每次只需找 deleted_at 早于阈值的行，
-- 部分索引避免全表扫（未删除的会话通常占绝大多数）
CREATE INDEX IF NOT EXISTS idx_conv_purge_due
    ON conversation (deleted_at)
    WHERE deleted_at IS NOT NULL AND purge_scheduled_at IS NULL;
