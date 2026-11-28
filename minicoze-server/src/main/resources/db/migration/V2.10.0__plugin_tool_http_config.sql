-- =====================================================================
-- V2.10.0  自定义 HTTP 工具：plugin_tool 增加类型与请求配置
--
-- 背景：PluginServiceImpl.addTool 原来用 BUILT_IN_TOOLS 白名单拦住了
--   所有自建工具，用户点「新增工具」只能挂那 6 个 Python 侧已注册的内置实现，
--   等于插件只是一个分组标签。本脚本给工具行补上"长什么样"的存储位，
--   配合代码侧放开白名单，用户才能建出真正能跑的 HTTP 工具。
--
-- 为什么用 JSONB 而不是拆成 url / method / headers 多列：
--   1. headers 是变长键值对，拆列只能塞字符串再自己解析，等于把 JSON 藏进 VARCHAR；
--   2. 以后要加 query 映射、body 模板、重试策略，拆列每加一项都要动一次 DDL；
--   3. 这些字段只在执行那一刻整体使用，没有任何按单字段查询/索引的需求。
--   jsonb 是唯一同时满足这三点的选择。
--
-- 为什么要 type 这一列而不是靠 http_config 是否为空判断：
--   内置工具的 http_config 恒为 NULL，而"配置还没填完的 HTTP 工具"也是 NULL。
--   用 NULL 区分两者会让"刚建好还没配"和"内置"变成同一状态，
--   列表页无法给出正确的类型标签，校验也写不干净。
--
-- 为什么加 ck_tool_http_config：
--   type = 'http' 却没有配置，是必然跑不起来的工具。这种行一旦落库，
--   只会在用户点「测试」时才炸，报出来的是"执行失败"而不是"配置缺失"，
--   排查方向会被带偏。建表期挡住比事后清数据便宜。
--
-- 与已有脚本的关系：只新增，不改任何 V1.5.x 已执行脚本（checksum 含注释，
--   改一个字符都会让 validate-on-migrate 启动失败）。
-- =====================================================================

ALTER TABLE plugin_tool
    ADD COLUMN IF NOT EXISTS type VARCHAR(20) NOT NULL DEFAULT 'builtin';

ALTER TABLE plugin_tool
    ADD COLUMN IF NOT EXISTS http_config JSONB;

ALTER TABLE plugin_tool
    ADD CONSTRAINT ck_tool_type CHECK (type IN ('builtin', 'http'));

ALTER TABLE plugin_tool
    ADD CONSTRAINT ck_tool_http_config CHECK (type <> 'http' OR http_config IS NOT NULL);

COMMENT ON COLUMN plugin_tool.type IS
    'builtin = Python 侧已注册的内置实现，code 必须命中白名单；http = 用户自建，按 http_config 发起真实请求';

COMMENT ON COLUMN plugin_tool.http_config IS
    '仅 type=http 时有值。结构：url / method / headers / timeoutMs / queryParams / bodyParams。headers 里的密钥在写入时加密，读取时不回显明文';
