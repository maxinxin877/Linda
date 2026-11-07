-- 1. 插入内置插件
INSERT INTO plugin (id, code, name, description, icon, type, status, created_at, updated_at)
VALUES
    (2000000000000000004, 'http__request', 'HTTP 请求', '向指定地址发起一次 HTTP 请求，返回状态码与响应体，供 Agent 调用自建服务。', '', 'builtin', 'active', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP),
    (2000000000000000005, 'math__calculator', '计算器', '四则运算与常用科学计算，支持表达式传入。', '', 'builtin', 'active', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
    ON CONFLICT (id) DO NOTHING;

-- 2. 插入对应的工具（也要同步修改 tool 的 code）
INSERT INTO plugin_tool (id, plugin_id, code, name, description, parameters, status, created_at, updated_at)
VALUES
-- HTTP 请求工具
(2100000000000000005, 2000000000000000004, 'http__request', 'HTTP 请求', '向指定地址发起一次 HTTP 请求', '{"type":"object","properties":{"url":{"type":"string","description":"目标URL"},"method":{"type":"string","enum":["GET","POST"],"description":"请求方法"}},"required":["url"]}', 'active', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP),
-- 计算器工具
(2100000000000000006, 2000000000000000005, 'math__calculator', '计算器', '数学表达式计算', '{"type":"object","properties":{"expression":{"type":"string","description":"数学表达式，例如 1+1"}},"required":["expression"]}', 'active', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
    ON CONFLICT (id) DO NOTHING;