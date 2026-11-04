-- 1) 列表接口
CREATE INDEX IF NOT EXISTS idx_workflow_list
    ON workflow (updated_at DESC, id DESC)
    WHERE deleted_at IS NULL;

-- 2) 运行流水按 tool_call_id 反查
CREATE INDEX IF NOT EXISTS idx_workflow_run_tool_call ON workflow_run (tool_call_id);

-- 3) 按会话消息回看运行轨迹
CREATE INDEX IF NOT EXISTS idx_workflow_run_message
    ON workflow_run (message_id) WHERE message_id IS NOT NULL;

-- 4) 运行历史列表
CREATE INDEX IF NOT EXISTS idx_workflow_run_recent
    ON workflow_run (workflow_id, started_at DESC);

-- 5) 插件流水
CREATE INDEX IF NOT EXISTS idx_invocation_tool_call
    ON plugin_invocation (tool_call_id);