-- 唯一约束与软删除天生冲突：uk_tool_plugin_code / uk_plugin_code 只看 (plugin_id, code)，
-- 不区分 deleted_at，于是删掉的工具仍然占着那个 code。用户删完想用同一个 code 重建，
-- 会永远撞 40901「该插件下工具 code 已存在」，而列表里根本看不到这条记录 —— 无法自查。
--
-- 改成部分唯一索引，只约束未删除的行：软删除后 code 立即可复用，
-- 同时在用中的 code 仍然唯一。约束名一并换掉，避免有人照着旧名去找。
ALTER TABLE plugin_tool DROP CONSTRAINT IF EXISTS uk_tool_plugin_code;
CREATE UNIQUE INDEX IF NOT EXISTS uk_tool_plugin_code_active
    ON plugin_tool (plugin_id, code) WHERE deleted_at IS NULL;

ALTER TABLE plugin DROP CONSTRAINT IF EXISTS uk_plugin_code;
CREATE UNIQUE INDEX IF NOT EXISTS uk_plugin_code_active
    ON plugin (code) WHERE deleted_at IS NULL;
