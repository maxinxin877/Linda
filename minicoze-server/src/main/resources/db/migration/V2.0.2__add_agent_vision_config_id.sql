ALTER TABLE agent_version
    ADD COLUMN IF NOT EXISTS vision_config_id BIGINT;

COMMENT ON COLUMN agent_version.vision_config_id IS
    '视觉理解模型配置 ID。NULL 表示该 Agent 未配置视觉理解模型。';

CREATE INDEX IF NOT EXISTS idx_agent_version_vision_config
    ON agent_version (vision_config_id)
    WHERE vision_config_id IS NOT NULL;
