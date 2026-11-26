-- 插件调用流水的「调用来源」三列。
--
-- 为什么现在才加：一期的流水只知道「谁的工具、成功与否、多久」，
-- 但排障时第一个问题往往是「这条调用是谁发起的」——Agent 对话、工作流节点、
-- 评测批次还是插件自身的测试按钮。三者共用一张流水表，没有来源列就只能靠
-- tool_call_id 的前缀猜（评测恰好用 eval- 前缀），猜错了会把评测流量算进线上成功率。
--
-- caller_user_id 单独存：流水没有 user 外键，靠 trace 反查会话再反查用户要连三张表，
-- 而且工作流/评测跑在异步线程里，trace 也可能被回收。直接写当时登录用户，
-- 没有登录身份（内部服务通道、调度线程）时留空。
--
-- retry_count：传输层重试现在最多 2 次，重试过的调用耗时天然偏高。
-- 不记次数就分不清「工具慢」和「第一次连不上、第二次才成功」。
ALTER TABLE plugin_invocation ADD COLUMN IF NOT EXISTS caller_source VARCHAR(20) NOT NULL DEFAULT 'unknown';
ALTER TABLE plugin_invocation ADD COLUMN IF NOT EXISTS caller_user_id BIGINT;
ALTER TABLE plugin_invocation ADD COLUMN IF NOT EXISTS retry_count INTEGER NOT NULL DEFAULT 0;

COMMENT ON COLUMN plugin_invocation.caller_source IS '调用来源：agent / workflow / eval / manual / api / unknown';
COMMENT ON COLUMN plugin_invocation.caller_user_id IS '发起调用的登录用户；内部服务或调度线程为 null';
COMMENT ON COLUMN plugin_invocation.retry_count IS '传输层重试次数，0 表示第一次就成功';

-- 看板要按来源拆成功率和耗时，只查 started_at 会全表扫
CREATE INDEX IF NOT EXISTS idx_invocation_source_time ON plugin_invocation (caller_source, started_at);
