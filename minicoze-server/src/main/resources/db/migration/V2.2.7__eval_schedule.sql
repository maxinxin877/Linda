-- 评测定时跑：只存「多久跑一次」，不引入 cron 表达式。
-- 评测量级很小（用例上限 200），固定间隔足够；
-- 用 cron 会让人以为支持复杂调度，实际只有一条 @Scheduled 扫描，表达不出那么细。
CREATE TABLE IF NOT EXISTS eval_schedule (
    id               BIGINT PRIMARY KEY,
    dataset_id       BIGINT      NOT NULL REFERENCES eval_dataset (id),
    name             VARCHAR(100),
    interval_minutes INTEGER     NOT NULL DEFAULT 1440,
    max_failures     INTEGER,
    enabled          BOOLEAN     NOT NULL DEFAULT TRUE,
    last_run_id      BIGINT,
    last_run_at      TIMESTAMP,
    next_run_at      TIMESTAMP,
    created_by       BIGINT,
    created_at       TIMESTAMP   NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at       TIMESTAMP   NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted_at       TIMESTAMP
);

-- 扫描条件是「启用 + 已到期」，必须走索引：每 60 秒扫一次全表会随数据集增长变慢
CREATE INDEX IF NOT EXISTS idx_eval_schedule_due
    ON eval_schedule (next_run_at) WHERE deleted_at IS NULL AND enabled = TRUE;

CREATE INDEX IF NOT EXISTS idx_eval_schedule_dataset
    ON eval_schedule (dataset_id) WHERE deleted_at IS NULL;
