-- 插件调用流水按 tool_call_id 反查（原写在 V1.2.4，版本号早于建表的 V1.5，全新库必失败）
CREATE INDEX IF NOT EXISTS idx_invocation_tool_call
    ON plugin_invocation (tool_call_id);