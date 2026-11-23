-- 工作流评测管理。
--
-- 为什么需要：工作流现在的验证手段是「人点一次运行，眼睛看结果」。改一句提示词、
-- 换一个模型、动一下条件分支，都只能靠人工回归，既覆盖不到边界，也说不清
-- 「这版比上版好在哪」。评测把用例、批量运行和评分固化下来，才能回答这三个问题：
-- 效果有没有退化、一次跑下来烧了多少 token、链路稳不稳。
--
-- 为什么拆四张表：
-- - eval_dataset 是「一组用例」，一个工作流可以有多个数据集（冒烟集、回归集、边界集）
-- - eval_case 是单条用例，入参与期望值都在这里，可以单独改、单独禁用
-- - eval_run 是一次批量执行，记快照（workflow_version）与汇总，保证可复现
-- - eval_case_result 是每条用例的明细，挂 workflow_run_id 指回真实运行记录，
--   这样「评测说通过了」可以直接点进去看那次运行的节点流水，而不是只有一句结论
--
-- 幂等：全部 IF NOT EXISTS。

CREATE TABLE IF NOT EXISTS eval_dataset (
    id BIGINT PRIMARY KEY,
    workflow_id BIGINT NOT NULL REFERENCES workflow (id),
    name VARCHAR(100) NOT NULL,
    description VARCHAR(500),
    created_by BIGINT NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted_at TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_eval_dataset_workflow
    ON eval_dataset (workflow_id) WHERE deleted_at IS NULL;

CREATE TABLE IF NOT EXISTS eval_case (
    id BIGINT PRIMARY KEY,
    dataset_id BIGINT NOT NULL REFERENCES eval_dataset (id),
    name VARCHAR(100) NOT NULL,
    input JSONB NOT NULL,
    expect JSONB NOT NULL,
    tags VARCHAR(200),
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_eval_case_dataset ON eval_case (dataset_id);

CREATE TABLE IF NOT EXISTS eval_run (
    id BIGINT PRIMARY KEY,
    dataset_id BIGINT NOT NULL REFERENCES eval_dataset (id),
    workflow_id BIGINT NOT NULL,
    workflow_version INTEGER,
    status VARCHAR(20) NOT NULL,
    total INTEGER NOT NULL DEFAULT 0,
    passed INTEGER NOT NULL DEFAULT 0,
    failed INTEGER NOT NULL DEFAULT 0,
    skipped INTEGER NOT NULL DEFAULT 0,
    halted_reason VARCHAR(500),
    total_tokens BIGINT NOT NULL DEFAULT 0,
    started_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    ended_at TIMESTAMP,
    created_by BIGINT NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_eval_run_dataset ON eval_run (dataset_id, started_at DESC);

CREATE TABLE IF NOT EXISTS eval_case_result (
    id BIGINT PRIMARY KEY,
    eval_run_id BIGINT NOT NULL REFERENCES eval_run (id),
    case_id BIGINT NOT NULL,
    case_name VARCHAR(100),
    workflow_run_id BIGINT,
    status VARCHAR(20) NOT NULL,
    passed BOOLEAN NOT NULL DEFAULT FALSE,
    duration_ms INTEGER,
    total_tokens BIGINT,
    output TEXT,
    scores JSONB,
    error_message VARCHAR(1000),
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_eval_case_result_run ON eval_case_result (eval_run_id);
