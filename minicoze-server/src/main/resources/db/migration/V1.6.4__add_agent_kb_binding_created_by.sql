ALTER TABLE agent_kb_binding
    ADD COLUMN created_by BIGINT;

CREATE INDEX idx_agent_kb_created_by
    ON agent_kb_binding(created_by)
    WHERE deleted_at IS NULL;

ALTER TABLE agent_plugin_binding
    ADD COLUMN created_by BIGINT;

ALTER TABLE agent_workflow_binding
    ADD COLUMN created_by BIGINT;

CREATE INDEX idx_agent_plugin_created_by
    ON agent_plugin_binding(created_by)
    WHERE deleted_at IS NULL;

CREATE INDEX idx_agent_workflow_created_by
    ON agent_workflow_binding(created_by)
    WHERE deleted_at IS NULL;
