-- 首响应时间：把「首个任意 token」与「首个正文 token」拆成两个指标。
--
-- 为什么需要这一列（2026-11-18 定案，见 docs/74 第三章）：
--   first_token_ms 只统计正文首字，不统计思维链首字。
--   而思维链是实打实推给前端、用户屏幕上在动的，所以 first_token_ms 测的是
--   「多久看到答案」，不是「多久看到反应」。
--   按这个口径去比较推理模型，会把「思考久但响应快」的模型误判成慢。
--
-- 两列的分工：
--   first_reasoning_ms  第一个任意 token（含思维链）→ 对外指标，代表用户感知的首字响应
--   first_token_ms      第一个正文 token            → 内部指标，代表答案开始输出
--
-- 允许为 NULL：历史数据没有这个值，填 0 会让统计把「未知」当「瞬时响应」。
-- 不设默认值，也不回填——回填只能拿 first_token_ms 冒充，那是伪造数据。
ALTER TABLE agent_trace ADD COLUMN IF NOT EXISTS first_reasoning_ms INTEGER;

COMMENT ON COLUMN agent_trace.first_reasoning_ms IS
    '首个任意 token（含思维链）的毫秒数；与 first_token_ms 并列，前者是用户感知的首字响应';
