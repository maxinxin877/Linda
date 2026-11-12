-- =============================================================================
-- V2.2.1  工作流运行可观测性（核心 C · 二期 2.2.x 号段）
--
-- 为什么从 V1.2.8 改名为 V2.2.1：二期迁移统一 V2 开头、按模块分号段（C=2.2.x）。
-- 同时规避一个真实陷阱：已有的 V1.10/V1.11 在数值上大于 1.2.8，
-- 继续用 1.2.x 会被 Flyway 当成 out-of-order 直接跳过。
--
-- 1) 节点状态放开 skipped：条件分支未命中的节点不执行，但要留一行记录，
--    否则前端只能靠"节点没出现"反推，状态展示与运行统计都对不上。
-- 2) 运行层补 token 统计列：一次运行可能调多次模型（多轮工具调用），
--    汇总值落在这里，失败时也要保留已产生的消耗，便于排查与后续计费。
--
-- 幂等：DROP CONSTRAINT IF EXISTS + ADD COLUMN IF NOT EXISTS，可重复执行。
-- =============================================================================

-- 1) 节点状态允许 skipped
ALTER TABLE workflow_run_node DROP CONSTRAINT IF EXISTS ck_node_status;
ALTER TABLE workflow_run_node ADD CONSTRAINT ck_node_status
    CHECK (status IN ('pending', 'running', 'success', 'failed', 'skipped'));

COMMENT ON COLUMN workflow_run_node.status IS
    '节点状态：pending 未开始 / running 执行中 / success 成功 / failed 失败 / skipped 分支未命中';

-- 2) 运行层 token 与模型调用次数
ALTER TABLE workflow_run ADD COLUMN IF NOT EXISTS prompt_tokens     INT;
ALTER TABLE workflow_run ADD COLUMN IF NOT EXISTS completion_tokens INT;
ALTER TABLE workflow_run ADD COLUMN IF NOT EXISTS total_tokens      INT;
ALTER TABLE workflow_run ADD COLUMN IF NOT EXISTS model_calls       INT;

COMMENT ON COLUMN workflow_run.prompt_tokens     IS '本次运行所有模型调用的输入 token 汇总';
COMMENT ON COLUMN workflow_run.completion_tokens IS '本次运行所有模型调用的输出 token 汇总';
COMMENT ON COLUMN workflow_run.total_tokens      IS '本次运行所有模型调用的总 token 汇总';
COMMENT ON COLUMN workflow_run.model_calls       IS '本次运行实际发起的模型调用次数（多轮工具调用逐次累加）';
