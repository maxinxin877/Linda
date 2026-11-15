-- =====================================================================
-- V1.5.6  统一内置插件 tool.code 命名规范，消除双前缀
-- 负责人：核心 F（humei）/ 核心 E（朱涛）
--
-- 原提交（297c37f）只建了空文件，代码与数据都没改，6 个插件仍全部是双前缀。
-- 本脚本按 docs/46 的方案补全：plugin_tool.code 去掉自带的 plugin.code 前缀。
--
-- 为什么必须改（2026-11-09 实测）：
--   核心 E 把模型看到的工具名编码为「plugin.code 两下划线 tool.code」。
--   现网 plugin_tool.code 大多自带 plugin.code 加两下划线的前缀，拼出来是双前缀：
--     weather__weather__get_weather
--     system__system__get_current_time
--
--   当前靠 Python 侧「精确剥掉 plugin.code 前缀」的兜底能跑通，但那只是因为
--   tool.code 恰好自带该前缀。同时这个名字对模型是噪音（同一个词重复两次），
--   也让 BUILT_IN_TOOLS 白名单混着写（前 4 项写成带前缀的样子、后 2 项是裸 code），
--   新增内置工具时极易写错且不立即报错。
--
-- 注意：本文件的注释里不能出现美元加大括号的占位符写法。Flyway 连注释一起做替换，
--   写了会直接启动失败：No value provided for placeholder。
--   这是本项目反复踩到的坑，见 docs/52。
--
-- 执行前提（顺序不能乱）：
--   1) 代码必须与之一同发布，否则窗口期内工具全部失效：
--      - minicoze-ai/app/agent/plugin_tools.py  Tool.name 与 AVAILABLE_TOOLS 键
--      - PluginServiceImpl.BUILT_IN_TOOLS
--   2) 执行前先确认影响范围：
--      SELECT plugin_id, code FROM plugin_tool WHERE code LIKE '%\_\_%';
--
-- 只改 plugin_tool.code，不动 plugin.code：
--   plugin.code 的 chk_plugin_code_no_separator 约束已由 V1.5.5 加上并实测生效。
--
-- 外键全部按 id 关联（agent_plugin_binding / plugin_invocation / plugin_tool
-- 都是 plugin_id），改 code 不影响任何关联关系。
-- =====================================================================

-- 逐条显式 UPDATE，不用正则批量改：便于 review，也便于回滚
UPDATE plugin_tool SET code = 'get_current_time'
 WHERE plugin_id = 1004 AND code = 'system__get_current_time';

UPDATE plugin_tool SET code = 'echo_text'
 WHERE plugin_id = 1004 AND code = 'system__echo_text';

UPDATE plugin_tool SET code = 'get_weather'
 WHERE plugin_id = 1001 AND code = 'weather__get_weather';

UPDATE plugin_tool SET code = 'web_search'
 WHERE plugin_id = 1002 AND code = 'search__web_search';

UPDATE plugin_tool SET code = 'calculator'
 WHERE plugin_id = 2000000000000000005 AND code = 'math__calculator';

UPDATE plugin_tool SET code = 'request'
 WHERE plugin_id = 2000000000000000004 AND code = 'http__request';

UPDATE plugin_tool SET code = 'echo_text'
 WHERE plugin_id = 2117245153099710465 AND code = 'system__echo_text';

-- 加约束前必须确认没有残留，否则本语句直接失败、服务起不来：
--   SELECT plugin_id, code FROM plugin_tool WHERE code LIKE '%\_\_%';
ALTER TABLE plugin_tool
    ADD CONSTRAINT chk_plugin_tool_code_no_separator
    CHECK (code NOT LIKE '%\_\_%');
