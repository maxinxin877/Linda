CREATE TABLE agent_kb_binding (
    id BIGINT PRIMARY KEY,
    agent_id BIGINT NOT NULL REFERENCES agent(id),
    knowledge_base_id BIGINT NOT NULL,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    top_k INTEGER,
    score_threshold NUMERIC(5,4),
    created_at TIMESTAMP(3) WITHOUT TIME ZONE NOT NULL DEFAULT LOCALTIMESTAMP(3),
    updated_at TIMESTAMP(3) WITHOUT TIME ZONE NOT NULL DEFAULT LOCALTIMESTAMP(3),
    deleted_at TIMESTAMP(3) WITHOUT TIME ZONE,
    CONSTRAINT ck_agent_kb_top_k CHECK (top_k IS NULL OR top_k > 0),
    CONSTRAINT ck_agent_kb_score CHECK (score_threshold IS NULL OR score_threshold BETWEEN 0 AND 1)
);
CREATE UNIQUE INDEX uk_agent_kb_active ON agent_kb_binding(agent_id, knowledge_base_id) WHERE deleted_at IS NULL;
CREATE INDEX idx_agent_kb_agent ON agent_kb_binding(agent_id) WHERE deleted_at IS NULL;

CREATE TABLE agent_workflow_binding (
    id BIGINT PRIMARY KEY,
    agent_id BIGINT NOT NULL REFERENCES agent(id),
    workflow_id BIGINT NOT NULL,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    config_json JSONB,
    created_at TIMESTAMP(3) WITHOUT TIME ZONE NOT NULL DEFAULT LOCALTIMESTAMP(3),
    updated_at TIMESTAMP(3) WITHOUT TIME ZONE NOT NULL DEFAULT LOCALTIMESTAMP(3),
    deleted_at TIMESTAMP(3) WITHOUT TIME ZONE
);
CREATE UNIQUE INDEX uk_agent_workflow_active ON agent_workflow_binding(agent_id, workflow_id) WHERE deleted_at IS NULL;
CREATE INDEX idx_agent_workflow_agent ON agent_workflow_binding(agent_id) WHERE deleted_at IS NULL;
