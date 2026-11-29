ALTER TABLE api_eval_experiment
    ADD COLUMN IF NOT EXISTS published_version_id BIGINT;

CREATE INDEX IF NOT EXISTS idx_eval_experiment_published_version
    ON api_eval_experiment (agent_id, published_version_id);

COMMENT ON COLUMN api_eval_experiment.published_version_id IS
    '创建实验时固定的 Agent 已发布版本；NULL 仅兼容旧实验记录';
