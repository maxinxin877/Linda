-- V1.0__create_agent_tables.sql
CREATE TABLE agent (
    id                  BIGINT PRIMARY KEY,
    created_by          BIGINT NOT NULL,
    name                VARCHAR(100) NOT NULL,
    description         VARCHAR(500),
    avatar_url          VARCHAR(500),
    status              VARCHAR(20) NOT NULL DEFAULT 'DRAFT',
    current_draft_id    BIGINT,
    published_version_id BIGINT,
    revision            BIGINT NOT NULL DEFAULT 0,
    created_at          TIMESTAMP(3) WITHOUT TIME ZONE NOT NULL
                            DEFAULT LOCALTIMESTAMP(3),
    updated_at          TIMESTAMP(3) WITHOUT TIME ZONE NOT NULL
                            DEFAULT LOCALTIMESTAMP(3),
    deleted_at          TIMESTAMP(3) WITHOUT TIME ZONE,

    CONSTRAINT ck_agent_status
        CHECK (status IN ('DRAFT', 'PUBLISHED', 'ARCHIVED')),
    CONSTRAINT ck_agent_revision
        CHECK (revision >= 0)
);

CREATE INDEX idx_agent_owner_updated
    ON agent (created_by, updated_at DESC)
    WHERE deleted_at IS NULL;

CREATE INDEX idx_agent_status_updated
    ON agent (status, updated_at DESC)
    WHERE deleted_at IS NULL;


CREATE TABLE agent_version (
    id              BIGINT PRIMARY KEY,
    agent_id        BIGINT NOT NULL,
    version_no      INTEGER NOT NULL,
    version_type    VARCHAR(20) NOT NULL,
    system_prompt   TEXT,
    welcome_message TEXT,
    model_config_id BIGINT,
    model_provider  VARCHAR(50),
    model_name      VARCHAR(100),
    temperature     NUMERIC(4,3),
    top_p           NUMERIC(4,3),
    max_tokens      INTEGER,
    created_by      BIGINT NOT NULL,
    created_at      TIMESTAMP(3) WITHOUT TIME ZONE NOT NULL
                        DEFAULT LOCALTIMESTAMP(3),
    published_at    TIMESTAMP(3) WITHOUT TIME ZONE,

    CONSTRAINT fk_agent_version_agent
        FOREIGN KEY (agent_id) REFERENCES agent(id),
    CONSTRAINT uk_agent_version_id_agent
        UNIQUE (id, agent_id),
    CONSTRAINT uk_agent_version_no
        UNIQUE (agent_id, version_no),
    CONSTRAINT ck_agent_version_type
        CHECK (version_type IN ('DRAFT', 'PUBLISHED')),
    CONSTRAINT ck_agent_temperature
        CHECK (temperature IS NULL OR temperature BETWEEN 0 AND 2),
    CONSTRAINT ck_agent_top_p
        CHECK (top_p IS NULL OR (top_p > 0 AND top_p <= 1)),
    CONSTRAINT ck_agent_max_tokens
        CHECK (max_tokens IS NULL OR max_tokens > 0)
);

-- Ensure each Agent version pointer targets a version owned by that same Agent.
ALTER TABLE agent
    ADD CONSTRAINT fk_agent_current_draft_version
        FOREIGN KEY (current_draft_id, id)
        REFERENCES agent_version (id, agent_id),
    ADD CONSTRAINT fk_agent_published_version
        FOREIGN KEY (published_version_id, id)
        REFERENCES agent_version (id, agent_id);

CREATE INDEX idx_agent_version_agent_type
    ON agent_version (agent_id, version_type, version_no DESC);

CREATE INDEX idx_agent_version_model_config
    ON agent_version (model_config_id)
    WHERE model_config_id IS NOT NULL;


CREATE TABLE agent_plugin_binding (
    id          BIGINT PRIMARY KEY,
    agent_id    BIGINT NOT NULL,
    plugin_id   BIGINT NOT NULL,
    enabled     BOOLEAN NOT NULL DEFAULT TRUE,
    config_json JSONB,
    sort_order  INTEGER NOT NULL DEFAULT 0,
    created_at  TIMESTAMP(3) WITHOUT TIME ZONE NOT NULL
                    DEFAULT LOCALTIMESTAMP(3),
    updated_at  TIMESTAMP(3) WITHOUT TIME ZONE NOT NULL
                    DEFAULT LOCALTIMESTAMP(3),
    deleted_at  TIMESTAMP(3) WITHOUT TIME ZONE,

    CONSTRAINT fk_agent_plugin_binding_agent
        FOREIGN KEY (agent_id) REFERENCES agent(id)
);

CREATE UNIQUE INDEX uk_agent_plugin_binding_active
    ON agent_plugin_binding (agent_id, plugin_id)
    WHERE deleted_at IS NULL;

CREATE INDEX idx_agent_plugin_binding_agent
    ON agent_plugin_binding (agent_id, sort_order)
    WHERE deleted_at IS NULL;

CREATE INDEX idx_agent_plugin_binding_plugin
    ON agent_plugin_binding (plugin_id)
    WHERE deleted_at IS NULL;


CREATE TABLE agent_config_snapshot (
    id               BIGINT PRIMARY KEY,
    agent_id         BIGINT NOT NULL,
    agent_version_id BIGINT NOT NULL,
    config_json      JSONB NOT NULL,
    config_hash      VARCHAR(64) NOT NULL,
    created_at       TIMESTAMP(3) WITHOUT TIME ZONE NOT NULL
                         DEFAULT LOCALTIMESTAMP(3),

    CONSTRAINT fk_agent_config_snapshot_agent
        FOREIGN KEY (agent_id) REFERENCES agent(id),
    CONSTRAINT fk_agent_config_snapshot_version
        FOREIGN KEY (agent_version_id) REFERENCES agent_version(id),
    CONSTRAINT uk_agent_config_snapshot_version
        UNIQUE (agent_version_id)
);

CREATE INDEX idx_agent_config_snapshot_agent_created
    ON agent_config_snapshot (agent_id, created_at DESC);
