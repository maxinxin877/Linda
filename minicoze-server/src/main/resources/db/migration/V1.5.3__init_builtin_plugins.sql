-- =============================================================================
-- MiniCoze 核心 F · 初始化内置插件与工具数据
-- =============================================================================

-- 1. 插入内置插件（系统时间、天气、搜索）
INSERT INTO plugin (id, code, name, description, icon, type, status, created_at, updated_at)
VALUES
    (2000000000000000001, 'system_plugin', '系统工具集', '包含时间获取、文本回显等系统基础功能', '', 'builtin', 'active', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP),
    (2000000000000000002, 'weather_plugin', '天气查询', '根据城市名称查询实时天气情况', '', 'builtin', 'active', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP),
    (2000000000000000003, 'search_plugin', '联网搜索', '根据关键词在互联网上搜索最新资讯', '', 'builtin', 'active', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
    ON CONFLICT (id) DO NOTHING;

-- 2. 插入对应的工具
INSERT INTO plugin_tool (id, plugin_id, code, name, description, parameters, status, created_at, updated_at)
VALUES
-- 系统时间
(2100000000000000001, 2000000000000000001, 'system__get_current_time', '获取当前时间', '获取当前的系统时间和日期', '{"type":"object","properties":{}}', 'active', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP),
-- 文本回显
(2100000000000000002, 2000000000000000001, 'system__echo_text', '文本回显', '回显用户输入的文本', '{"type":"object","properties":{"text":{"type":"string","description":"需要回显的文本"}},"required":["text"]}', 'active', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP),
-- 天气
(2100000000000000003, 2000000000000000002, 'weather__get_weather', '查天气', '查询指定城市的天气情况', '{"type":"object","properties":{"city":{"type":"string","description":"城市名称"}},"required":["city"]}', 'active', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP),
-- 搜索
(2100000000000000004, 2000000000000000003, 'search__web_search', '网页搜索', '联网搜索最新资讯', '{"type":"object","properties":{"query":{"type":"string","description":"搜索关键词"}},"required":["query"]}', 'active', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
    ON CONFLICT (id) DO NOTHING;