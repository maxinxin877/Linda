-- 评测管理通用化：一套表同时承载「工作流评测」与「插件评测」。
--
-- 为什么不另建一套 plugin_eval_*：批次执行、中止、逐条明细、报告聚合是同构的，
-- 复制一份的代价是两套接口、两套前端、两份 bug。这里只加目标维度，批次逻辑全部复用。
--
-- V2.2.4 已经执行过的环境不能改它，所以列的新增与放宽都必须放在本脚本里，
-- 并且每一步都写成幂等的（IF NOT EXISTS / IF EXISTS）。

ALTER TABLE eval_dataset ADD COLUMN IF NOT EXISTS target_type VARCHAR(20) NOT NULL DEFAULT 'workflow';
ALTER TABLE eval_dataset ADD COLUMN IF NOT EXISTS target_id BIGINT;
ALTER TABLE eval_dataset ADD COLUMN IF NOT EXISTS tool_code VARCHAR(100);

-- 存量行补 target_id：V2.2.4 时期只有工作流数据集，workflow_id 就是它的目标
UPDATE eval_dataset SET target_id = workflow_id WHERE target_id IS NULL AND workflow_id IS NOT NULL;

-- 插件数据集没有工作流，这一列必须可空
ALTER TABLE eval_dataset ALTER COLUMN workflow_id DROP NOT NULL;

ALTER TABLE eval_run ADD COLUMN IF NOT EXISTS target_type VARCHAR(20) NOT NULL DEFAULT 'workflow';
ALTER TABLE eval_run ADD COLUMN IF NOT EXISTS plugin_id BIGINT;
ALTER TABLE eval_run ADD COLUMN IF NOT EXISTS tool_code VARCHAR(100);
ALTER TABLE eval_run ALTER COLUMN workflow_id DROP NOT NULL;

-- 明细表留一个 trace_id：插件评测失败时要能用它去 plugin_invocation 里找到那次调用
ALTER TABLE eval_case_result ADD COLUMN IF NOT EXISTS trace_id VARCHAR(64);

CREATE INDEX IF NOT EXISTS idx_eval_dataset_target ON eval_dataset (target_type, target_id)
    WHERE deleted_at IS NULL;
