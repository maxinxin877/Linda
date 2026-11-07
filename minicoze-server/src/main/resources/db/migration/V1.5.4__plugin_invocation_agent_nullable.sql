-- 插件「测试」按钮要能独立执行工具，不依赖 Agent 上下文。
-- 原 V1.5 把 plugin_invocation.agent_id 建成 NOT NULL，导致：
--   POST /plugins/{pluginId}/tools/{toolId}/test  → 插入流水时 agent_id=null → 23502 违反非空约束 → 500。
-- 手工测试本就没有 agent 归属，放开为可空；真正由 Agent 调用的流水仍会写入 agent_id。
ALTER TABLE plugin_invocation ALTER COLUMN agent_id DROP NOT NULL;

COMMENT ON COLUMN plugin_invocation.agent_id IS '发起调用的 Agent；手工测试（插件测试按钮）为 NULL';
