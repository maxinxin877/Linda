-- =====================================================================
-- V1.5.8  内置插件 tool.code 去除冗余前缀（重新执行 docs/46 的终版方案）
-- 负责人：核心 E（朱涛）/ 核心 F
--
-- 背景：V1.5.6 做过这个改名，但 23 分钟后被 V1.5.7 回滚了。
--       V1.5.7 的注释写「核心 F 的约定是 tool.code 保持原样」，
--       而那份约定的依据是一句错误的判断：它把 http_request__http__request
--       描述成「前缀不重复」，可这个串里 http 出现了两次，明显是双前缀。
--
-- 现在必须重做，因为回滚之后出现了功能性故障（2026-11-18 实测）：
--   模型看到的工具名是 weather__weather__get_weather 这种重复形态，
--   它返回的 function.name 直接是空串，Python 侧报「未注册的工具」。
--   近 4 小时 24 次工具调用全部失败，plugin_invocation 一条记录都没写进去
--   （失败发生在调用核心 F 之前）。
--
-- 为什么要新版本号而不是改 V1.5.6 / V1.5.7：
--   两者都已在 flyway_schema_history 里记为 success，
--   回头修改已执行脚本会让 checksum 校验失败，全队本地库直接起不来。
--   已执行的迁移一律只能新增版本号。
--
-- 必须与以下代码同一批次发布，否则窗口期内内置工具全部失效：
--   - minicoze-server/.../PluginServiceImpl.java  BUILT_IN_TOOLS（裸名）
--   - minicoze-ai/app/agent/plugin_tools.py  _BASE_TOOLS / _BARE_TOOLS
--
-- 外键全部按 id 关联（agent_plugin_binding / plugin_invocation / plugin_tool
-- 都是 plugin_id），改 code 不影响任何关联关系。
--
-- 幂等：WHERE 里带目标值判断，重复执行不报错。
-- =====================================================================

-- 逐条显式 UPDATE（不用正则批量改，便于 review 和回滚）
UPDATE plugin_tool SET code = 'get_weather'
 WHERE plugin_id = 1001 AND code = 'weather__get_weather';

UPDATE plugin_tool SET code = 'web_search'
 WHERE plugin_id = 1002 AND code = 'search__web_search';

UPDATE plugin_tool SET code = 'get_current_time'
 WHERE plugin_id = 1004 AND code = 'system__get_current_time';

UPDATE plugin_tool SET code = 'echo_text'
 WHERE plugin_id = 1004 AND code = 'system__echo_text';

-- 注意这一条：e2e 插件的 tool.code 原本是 system__echo_text（前缀取自别的插件）
UPDATE plugin_tool SET code = 'echo_text'
 WHERE plugin_id = 2117245153099710465 AND code = 'system__echo_text';

UPDATE plugin_tool SET code = 'request'
 WHERE plugin_id = 2000000000000000004 AND code = 'http__request';

UPDATE plugin_tool SET code = 'calculator'
 WHERE plugin_id = 2000000000000000005 AND code = 'math__calculator';

-- 约束：plugin_tool.code 不允许含 __
--
-- 这条约束 V1.5.6 加过、V1.5.7 删了，这里重新加上。
-- 它是「以后不会再拼出双前缀」的唯一机械保障 —— 没有它，
-- 任何人新建 tool.code 时带上 __，同样的故障会再回来一次，
-- 而且只会在模型真的调用时暴露。
--
-- 注意 plugin 表的 chk_plugin_code_no_separator 已由 V1.5.5 添加，此处不要重复。
ALTER TABLE plugin_tool
    ADD CONSTRAINT chk_plugin_tool_code_no_separator
    CHECK (code NOT LIKE '%\_\_%');
