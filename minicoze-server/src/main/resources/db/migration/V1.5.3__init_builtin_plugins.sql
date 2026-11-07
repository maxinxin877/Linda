-- =============================================================================
-- 内置插件种子数据：天气查询 / 联网搜索 / 系统内置工具
--
-- 背景：原 V1.5.3__init_builtin_plugins.sql（作者 humei，d9e0ac5）已按组长要求移除（50f0b4b），
--       此后仓库里只剩 V1.5.1 的 HTTP 请求 + 计算器，新机器建库只能看到 2 个内置插件。
--       本次沿用同一个版本号 1.5.3 重新提交，内容已按下述约定重写。
--
-- ⚠️ 复用已执行过的版本号会带来 Flyway checksum 冲突。
--   跑过老 1.5.3 的机器，flyway_schema_history 里那一行记的是老内容的 checksum，
--   而 application.yml 开着 validate-on-migrate: true，启动会直接失败并报：
--     Migration checksum mismatch for migration version 1.5.3
--   这类机器必须先清掉那一行历史再启动（只删历史行，不动 plugin / plugin_tool 的数据行）：
--     BEGIN;
--     DELETE FROM flyway_schema_history WHERE version = '1.5.3';
--     COMMIT;
--   清完后本脚本按 code 判重，不会在那些机器上插出重复数据。
--
-- 幂等要求（三条，改动本文件前请先读懂）：
--   1. 已存在同 code 的插件时不重复插入 —— uk_plugin_code 是唯一约束，按 code 判重。
--   2. 老版 V1.5.3 用的是 weather_plugin / search_plugin / system_plugin 这套编码，
--      跑过它、库里还留着那三行的机器，不能再补一套短名插件，否则列表会凭空翻倍。
--   3. 工具挂在「本机实际存在的那一行的 plugin_id」上，不写死外键，
--      否则在已有插件但 id 不同的机器上会插出指向空插件的孤儿工具。
--
-- 编码约定：plugin.code 用短名（weather），plugin_tool.code 用全名（weather__get_weather）。
-- 全名同时是 Java 侧 BUILT_IN_TOOLS 白名单和 Python 侧 AVAILABLE_TOOLS 注册表的键，三者必须一致。
-- =============================================================================

-- 1. 插件（容器）
INSERT INTO plugin (id, code, name, description, icon, type, status, created_at, updated_at)
SELECT v.id, v.code, v.name, v.description, '', 'builtin', 'active', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP
FROM (VALUES
    (1001::bigint, 'weather', '天气查询',
     '查询指定城市的实时天气与未来几天预报，支持按城市名称查询，返回温度、天气状况与风力等级。'),
    (1002::bigint, 'search', '联网搜索',
     '调用搜索引擎抓取候选网页，返回标题、摘要与原文链接，供 Agent 在回答前检索资料。'),
    (1004::bigint, 'system', '系统内置工具',
     '不依赖任何外部服务的基础工具：取服务器当前时间、回显文本。真执行链路验证首选它。')
) AS v(id, code, name, description)
WHERE NOT EXISTS (
    SELECT 1 FROM plugin e WHERE e.code = v.code OR e.code = v.code || '_plugin'
)
ON CONFLICT DO NOTHING;

-- 2. 工具（最小可调用单元），挂到本机真实存在的插件行上
INSERT INTO plugin_tool
    (id, plugin_id, code, name, description, parameters, output_schema, status, created_at, updated_at)
SELECT v.id, p.id, v.code, v.name, v.description,
       v.parameters::json, v.output_schema::json, 'active', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP
FROM (VALUES
    (2001::bigint, 'weather', 'weather__get_weather', '实时天气',
     '查询指定城市的实时天气，返回当前温度、天气状况与体感温度。',
     '{"type":"object","properties":{"city":{"type":"string","description":"城市名称，例如 杭州"},"unit":{"type":"string","enum":["celsius","fahrenheit"],"description":"温度单位"}},"required":["city"]}',
     '{"type":"object","properties":{"city":{"type":"string","description":"查询的城市"},"weather":{"type":"string","description":"天气状况"},"temp":{"type":"string","description":"当前温度，带 ℃ 单位"},"error":{"type":"string","description":"查询失败时的错误信息"}},"required":["city","weather","temp"]}'),
    (2003::bigint, 'search', 'search__web_search', '网页搜索',
     '检索关键词相关的网页，返回标题、摘要与链接列表。',
     '{"type":"object","required":["query"],"properties":{"query":{"type":"string","description":"搜索关键词"},"top_k":{"type":"integer","description":"返回条数"},"filters":{"type":"object","properties":{"site":{"type":"string","description":"限定站点域名"}},"description":"过滤条件，站级嵌套入参"}}}',
     '{"type":"object","properties":{"query":{"type":"string","description":"搜索关键词"},"results":{"type":"array","items":{"type":"string"},"description":"命中结果列表，每项形如「【标题】: 摘要」"},"error":{"type":"string","description":"执行失败时的错误信息"}},"required":["query","results"]}'),
    (2005::bigint, 'system', 'system__get_current_time', '当前时间',
     '返回服务器当前时间，格式 YYYY-MM-DD HH:mm:ss。无任何入参。',
     '{"type":"object","properties":{}}',
     '{"type":"object","properties":{"current_time":{"type":"string","description":"服务器时间"}}}'),
    (2006::bigint, 'system', 'system__echo_text', '文本回显',
     '把传入的 text 原样返回，用来验证参数是否真的透传到了执行器。',
     '{"type":"object","properties":{"text":{"type":"string","description":"要回显的文本"}},"required":["text"]}',
     '{"type":"object","properties":{"echo":{"type":"string","description":"原样回显的文本"}},"required":["echo"]}')
) AS v(id, plugin_code, code, name, description, parameters, output_schema)
JOIN plugin p
    ON p.code = v.plugin_code AND p.deleted_at IS NULL
WHERE NOT EXISTS (
    SELECT 1 FROM plugin_tool t WHERE t.code = v.code AND t.deleted_at IS NULL
)
ON CONFLICT DO NOTHING;
