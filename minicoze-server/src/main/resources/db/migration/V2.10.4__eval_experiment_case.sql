ALTER TABLE api_eval_experiment
    ADD COLUMN IF NOT EXISTS case_id BIGINT;

CREATE INDEX IF NOT EXISTS idx_eval_experiment_case
    ON api_eval_experiment (case_id);
