-- =====================================================================
-- V1.5.5  内置插件 code 改名：plugin.code 禁止含 __
-- 负责人：核心 F（本次由核心 E 朱涛代为执行，已与核心 F 确认）
--
-- 背景：核心 E 把工具名编码为 plugin.code 加两个下划线再加 tool.code。
--       math__calculator / http__request 这两个内置插件的 plugin.code
--       含 __，且与 tool.code 完全相同，拼出的工具名如
--       math__calculator__math__calculator 无法正确反推 tool.code，
--       核心 F 按 (plugin_id, code) 查不到工具 → 404「该插件下工具不存在」，
--       且该失败发生在写 plugin_invocation 之前，链路页看不到任何记录。
--
-- 🔴 注意：本脚本的注释里绝不能出现美元符号加大括号的占位符写法。
--    Flyway 会把 SQL 脚本里的占位符语法当真解析，配置里没定义就启动失败
--    （本次第一版就栽在这里：No value provided for placeholder）。
--
-- 🔴 执行前提（顺序不能乱，代码必须先于本脚本上线）：
--    1) PluginServiceImpl.BUILT_IN_TOOLS 已同步为 http_request / math_calculator
--    2) 核心 E 已下发 pluginCode（AgentTool.pluginCode），Python 按已知前缀精确剥离
--    代码与数据不同步的窗口期内，这两个内置工具会失效。
--
-- 为什么不改 tool.code：
--    plugin_tool 的唯一约束是 (plugin_id, code)，tool.code 允许含 __，
--    且它是拼接的后一段，不影响解析。动它收益为零、风险更大。
--
-- 外键全部按 id 关联（agent_plugin_binding / plugin_invocation / plugin_tool
-- 都是 plugin_id），改 code 不影响任何关联。
-- =====================================================================

UPDATE plugin SET code = 'http_request'    WHERE id = 2000000000000000004;
UPDATE plugin SET code = 'math_calculator' WHERE id = 2000000000000000005;

-- 加约束前先确认没有其它违规数据，否则本语句会直接失败。
-- 本地实测：仅上面两条，改完即为 0 条。
ALTER TABLE plugin
    ADD CONSTRAINT chk_plugin_code_no_separator
    CHECK (code NOT LIKE '%\_\_%');

COMMENT ON CONSTRAINT chk_plugin_code_no_separator ON plugin IS
    'plugin.code 禁止含 __：核心 E 用 plugin.code + 双下划线 + tool.code 编码工具名，'
    '含 __ 会让反推 tool.code 产生歧义，导致工具查不到。';
