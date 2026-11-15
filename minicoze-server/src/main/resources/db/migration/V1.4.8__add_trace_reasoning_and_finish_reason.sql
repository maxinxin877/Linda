-- =====================================================================
-- V1.4.8  agent_trace 增加思考 token 与结束原因
-- 负责人：朱涛（涛哥）
--
-- 不开新版本号改 V1.4.4：已执行过的脚本连注释都不能动，
-- Flyway checksum 含注释，改了全队本地库都会启动报错。
--
-- 背景（2026-11-09 实测）：
--   推理模型的思考过程 reasoning_content 与正文 content 共用同一个 max_tokens。
--   长推理会把预算整段吃光，finish_reason 变成 length，正文一个 token 都没输出。
--   用户侧表现为「页面一片空白且没有任何报错」，而 agent_trace.status 仍是
--   SUCCEEDED，链路追踪页完全看不出这轮其实被截断了。
--
--   当时只能靠「first_token_ms 是否等于 duration_ms」去猜，
--   或者去翻 Python 日志里的 reasoningTokens。加两列把结论直接落到链路表上。
--
-- reasoning_tokens 默认 0：非推理模型确实没有思考 token，0 与「有值但为 0」语义一致。
-- finish_reason 允许 NULL：历史数据没有这个信息，用 NULL 表示「未知」比填 'stop' 诚实
--   ——填 stop 会让老数据看起来像「正常结束且未被截断」。
-- =====================================================================

ALTER TABLE agent_trace
    ADD COLUMN IF NOT EXISTS reasoning_tokens INTEGER NOT NULL DEFAULT 0;

ALTER TABLE agent_trace
    ADD COLUMN IF NOT EXISTS finish_reason VARCHAR(32);

COMMENT ON COLUMN agent_trace.reasoning_tokens IS
    '本轮的思考 token 数（推理模型的 reasoning_tokens）。与 completion_tokens 分开记：'
    '推理模型把思考也算进输出预算，「正文没出来但 completion 满了」只有拆开才看得懂。';

COMMENT ON COLUMN agent_trace.finish_reason IS
    '结束原因：stop / length / tool_limit 等。length 表示被 max_tokens 截断，'
    '链路页据此提示「内容不完整」。NULL 表示历史数据没有该信息。';
