-- 1) 列表接口
--    注意 V1.2.3 已用同名索引建过「只有 updated_at DESC」的版本，
--    这里的 IF NOT EXISTS 会因此静默跳过，composite 排序键永远不生效。
--    同名索引没法就地纠正，真正的重建放在 V1.2.5。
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

-- 5) 插件流水索引不在这里建：plugin_invocation 由 V1.5 建表，而 Flyway 按版本号升序执行，
--    1.2.4 先于 1.5，全新库跑到这里时表还不存在，会直接
--        ERROR: relation "plugin_invocation" does not exist
--    真实事故：合并后 CI/新检出环境的 58 个 Spring 上下文用例集体报
--    「ApplicationContext failure threshold exceeded」，看起来像断言全红，实则是这条迁移失败。
--    该索引已挪到 V1.5.2，确保建表之后才执行。