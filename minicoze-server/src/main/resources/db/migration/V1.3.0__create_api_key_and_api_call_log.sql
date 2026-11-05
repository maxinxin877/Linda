-- V1.3.0__create_api_key_and_api_call_log.sql
-- API Key 登记表 + 调用流水表
-- 核心 D（Agent SDK / API 封装）一期 Flyway 版本前缀：V1.3.x

CREATE TABLE IF NOT EXISTS api_key (
    id              BIGINT       CONSTRAINT pk_api_key PRIMARY KEY,
    user_id         BIGINT       NOT NULL,
    name            VARCHAR(64)  NOT NULL,
    key_prefix      VARCHAR(8)   NOT NULL,
    key_hash        VARCHAR(128) NOT NULL,
    scope           JSONB        NOT NULL DEFAULT '{"agents": ["*"], "tools": []}',
    qps_limit       INTEGER      NOT NULL DEFAULT 10,
    daily_limit     INTEGER      NOT NULL DEFAULT 1000,
    status          VARCHAR(16)  NOT NULL DEFAULT 'active',
    last_used_at    TIMESTAMP,
    created_at      TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at      TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    revoked_at      TIMESTAMP,
    idempotency_key VARCHAR(64),
    CONSTRAINT uk_api_key_key_hash UNIQUE (key_hash),
    CONSTRAINT uk_api_key_idempotency_key UNIQUE (idempotency_key)
    );

CREATE INDEX IF NOT EXISTS idx_api_key_user_id ON api_key (user_id);

COMMENT ON TABLE api_key IS 'API Key 登记表';
COMMENT ON COLUMN api_key.id IS '雪花 ID，应用层生成（非自增）';
COMMENT ON COLUMN api_key.key_prefix IS '明文前 5 位，如 sk-ab，仅用于列表脱敏展示';
COMMENT ON COLUMN api_key.key_hash IS 'SHA-256(明文 + 盐)，鉴权热路径 O(1) 命中；明文永不落库';
COMMENT ON COLUMN api_key.status IS 'active / revoked（终态不可逆）';
COMMENT ON COLUMN api_key.revoked_at IS '仅 revoke 写入；rotate 不写此列，否则新 Key 会被判已撤销';
COMMENT ON COLUMN api_key.idempotency_key IS '创建接口的幂等键，24h 内去重；冲突即命中去重，回吐首次记录不报错';

CREATE TABLE IF NOT EXISTS api_call_log (
    id                BIGSERIAL CONSTRAINT pk_api_call_log PRIMARY KEY,
    request_id        VARCHAR(32),
    trace_id          VARCHAR(32),
    api_key_id        BIGINT,
    user_id           BIGINT,
    agent_id          BIGINT,
    endpoint          VARCHAR(255),
    method            VARCHAR(16),
    request_body      TEXT,
    response_body     TEXT,
    response_status   INTEGER,
    prompt_tokens     INTEGER,
    completion_tokens INTEGER,
    total_tokens      INTEGER,
    duration_ms       INTEGER,
    error_code        VARCHAR(64),
    client_ip         VARCHAR(64),
    user_agent        VARCHAR(512),
    upstream_trace_id VARCHAR(32),
    created_at        TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
    );

CREATE INDEX IF NOT EXISTS idx_call_log_key_created ON api_call_log (api_key_id, created_at);
CREATE INDEX IF NOT EXISTS idx_call_log_user_created ON api_call_log (user_id, created_at);
CREATE INDEX IF NOT EXISTS idx_call_log_request_id ON api_call_log (request_id);
CREATE INDEX IF NOT EXISTS idx_call_log_trace_id ON api_call_log (trace_id);
CREATE INDEX IF NOT EXISTS idx_call_log_upstream_trace ON api_call_log (upstream_trace_id);
CREATE INDEX IF NOT EXISTS idx_call_log_created ON api_call_log (created_at);

-- PG 部分索引：只索引失败调用，体积小，错误排查专用
CREATE INDEX IF NOT EXISTS idx_call_log_error
    ON api_call_log (created_at) WHERE response_status >= 400;

COMMENT ON TABLE api_call_log IS 'API 调用流水表，只追加不修改（流式占位行除外）';
COMMENT ON COLUMN api_call_log.trace_id IS '对外的 32 位十六进制 traceId，不用于跨系统关联';
COMMENT ON COLUMN api_call_log.upstream_trace_id IS '调核心 E 时新生成的上游 traceId，排障用它才能对上 E 侧日志';
COMMENT ON COLUMN api_call_log.error_code IS '失败错误码，如 40101 / 42900；成功时为空';
