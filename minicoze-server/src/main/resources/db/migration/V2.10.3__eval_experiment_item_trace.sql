ALTER TABLE api_eval_experiment_item
    ADD COLUMN IF NOT EXISTS trace_id VARCHAR(32);

CREATE INDEX IF NOT EXISTS idx_eval_experiment_item_trace
    ON api_eval_experiment_item (trace_id)
    WHERE trace_id IS NOT NULL;
