-- V2.0.3 Agent 发布一致性：发布版本绑定快照
--
-- 绑定快照与 agent_version 同事务写入。空快照是合法的「零绑定」，
-- 由 agent_config_snapshot.binding_snapshot_complete 明确区分历史缺失快照。
-- 插件、知识库当前没有独立版本表，resource_version 允许 NULL；工作流
-- 发布时写入 workflow_version.version_no。

ALTER TABLE agent_config_snapshot
    ADD COLUMN IF NOT EXISTS binding_snapshot_format INTEGER;

ALTER TABLE agent_config_snapshot
    ADD COLUMN IF NOT EXISTS binding_snapshot_complete BOOLEAN;

CREATE TABLE IF NOT EXISTS agent_version_binding_snapshot (
    id                BIGINT PRIMARY KEY,
    agent_id          BIGINT NOT NULL,
    agent_version_id  BIGINT NOT NULL,
    resource_type     VARCHAR(32) NOT NULL,
    resource_id       BIGINT NOT NULL,
    resource_version  VARCHAR(64),
    enabled           BOOLEAN NOT NULL DEFAULT TRUE,
    sort_order        INTEGER NOT NULL DEFAULT 0,
    top_k             INTEGER,
    score_threshold   NUMERIC(4,3),
    config_json       JSONB,
    created_at        TIMESTAMP(3) WITHOUT TIME ZONE NOT NULL DEFAULT LOCALTIMESTAMP(3),

    CONSTRAINT ck_agent_version_binding_type
        CHECK (resource_type IN ('PLUGIN', 'KNOWLEDGE_BASE', 'WORKFLOW')),
    CONSTRAINT ck_agent_version_binding_topk
        CHECK (top_k IS NULL OR top_k BETWEEN 1 AND 20),
    CONSTRAINT ck_agent_version_binding_score
        CHECK (score_threshold IS NULL OR score_threshold BETWEEN 0 AND 1),
    CONSTRAINT fk_agent_version_binding_agent
        FOREIGN KEY (agent_id) REFERENCES agent(id),
    CONSTRAINT fk_agent_version_binding_version
        FOREIGN KEY (agent_version_id) REFERENCES agent_version(id),
    CONSTRAINT uk_agent_version_binding_resource
        UNIQUE (agent_version_id, resource_type, resource_id)
);

CREATE INDEX IF NOT EXISTS idx_agent_version_binding_agent_version
    ON agent_version_binding_snapshot (agent_id, agent_version_id, resource_type, sort_order, id);

COMMENT ON TABLE agent_version_binding_snapshot IS 'Agent 发布版本的插件、知识库、工作流绑定快照';
COMMENT ON COLUMN agent_config_snapshot.binding_snapshot_complete IS 'true 表示绑定快照已完整写入，true 且无明细表示合法零绑定';
