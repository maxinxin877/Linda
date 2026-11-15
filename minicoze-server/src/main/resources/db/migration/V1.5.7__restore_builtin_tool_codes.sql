-- =====================================================================
-- V1.5.7  回滚 tool.code 改名，恢复内置插件原始 tool.code
-- 负责人：核心 E（朱涛）
--
-- 背景：V1.5.6 一度把 plugin_tool.code 去掉前缀（http__request → request），
-- 但核心 F 的约定是「只规范 plugin.code，tool.code 保持原样」。
-- 两者的差别：
--   核心 F 约定 → 模型看到 http_request__http__request（前缀不重复，但 tool.code 自身含下划线）
--   上一版改法 → 模型看到 http_request__request
--
-- 为避免与核心 F 的 BUILT_IN_TOOLS 白名单和数据约定冲突，这里恢复 tool.code，
-- 并撤掉加在 plugin_tool.code 上的禁止双下划线约束。
--
-- 为什么要用新版本号而不是改 V1.5.6：
--   V1.5.6 已在多个环境的 flyway_schema_history 里记为 success，
--   回头修改已执行脚本会让 checksum 校验失败，全队本地库直接起不来。
--   已执行的迁移一律只能新增版本号。
--
-- 幂等：WHERE 里带上目标值判断，重复执行不报错。
-- =====================================================================

-- 先撤约束，否则下面的 UPDATE 会因为 code 含双下划线被拒绝
ALTER TABLE plugin_tool
    DROP CONSTRAINT IF EXISTS chk_plugin_tool_code_no_separator;

-- 恢复为原始 tool.code
UPDATE plugin_tool SET code = 'system__get_current_time'
 WHERE plugin_id = 1004 AND code = 'get_current_time';

UPDATE plugin_tool SET code = 'system__echo_text'
 WHERE plugin_id = 1004 AND code = 'echo_text';

UPDATE plugin_tool SET code = 'weather__get_weather'
 WHERE plugin_id = 1001 AND code = 'get_weather';

UPDATE plugin_tool SET code = 'search__web_search'
 WHERE plugin_id = 1002 AND code = 'web_search';

UPDATE plugin_tool SET code = 'math__calculator'
 WHERE plugin_id = 2000000000000000005 AND code = 'calculator';

UPDATE plugin_tool SET code = 'http__request'
 WHERE plugin_id = 2000000000000000004 AND code = 'request';

UPDATE plugin_tool SET code = 'system__echo_text'
 WHERE plugin_id = 2117245153099710465 AND code = 'echo_text';
