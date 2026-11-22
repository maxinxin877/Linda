ALTER TABLE agent_version
    ADD COLUMN IF NOT EXISTS tool_call_limit INTEGER;

COMMENT ON COLUMN agent_version.tool_call_limit IS
    '工具调用轮数上限。NULL 表示沿用全局默认值 3 轮。';

DO $migration$
BEGIN
    IF NOT EXISTS (
        SELECT 1
        FROM pg_constraint
        WHERE conname = 'ck_agent_version_tool_call_limit'
    ) THEN
        ALTER TABLE agent_version
            ADD CONSTRAINT ck_agent_version_tool_call_limit
            CHECK (tool_call_limit IS NULL OR tool_call_limit BETWEEN 1 AND 10);
    END IF;
END $migration$;
