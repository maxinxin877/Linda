-- 准备阶段耗时：从请求进入 prepare 到 start 帧可以发出的毫秒数。
--
-- 为什么需要这一列（docs/74 第四章 4.5）：
--   prepare() 全程跑在**请求线程**且持会话行锁（FOR UPDATE），
--   这段时间前端连 start 帧都收不到，是完全的空白期。
--   此前没有任何指标能看到它，所以「首字慢」到底是不是 prepare 造成的，
--   只能靠猜——本次审查里那个「2-6ms」就是估的，不是实测。
--
-- 与 first_token_ms / first_reasoning_ms 的关系：
--   那两项从 **Python 侧开始执行**起算，不含 prepare。
--   本列是它们前面的一段，两者相加才是用户从点击到看到反应的完整时长。
--
-- 允许为 NULL：历史数据没测过。填 0 会让统计把「未知」当「零耗时」。
ALTER TABLE agent_trace ADD COLUMN IF NOT EXISTS prepare_cost_ms INTEGER;

COMMENT ON COLUMN agent_trace.prepare_cost_ms IS
    'prepare 阶段耗时（毫秒）：请求线程内落库 + 持行锁的时间，在首字指标之前';
