-- MiniCoze plugin/workflow integration fixtures
-- Run inside the pgvector container with database role minicoze.

INSERT INTO plugin (id, code, name, description, icon, "type", status, created_at, updated_at)
VALUES (
  2111635918304092162,
  'weather_plugin_test',
  '天气查询插件',
  '联调测试用',
  '',
  'builtin',
  'active',
  CURRENT_TIMESTAMP,
  CURRENT_TIMESTAMP
)
ON CONFLICT (id) DO NOTHING;

INSERT INTO plugin_tool (id, plugin_id, code, name, description, parameters, status, created_at, updated_at)
VALUES (
  2111636142665801729,
  2111635918304092162,
  'weather_plugin_test__get_weather',
  '查天气',
  '查天气',
  '{"type":"object","properties":{"city":{"type":"string"}},"required":["city"]}',
  'active',
  CURRENT_TIMESTAMP,
  CURRENT_TIMESTAMP
)
ON CONFLICT (id) DO NOTHING;

INSERT INTO workflow (id, code, name, description, definition, status, created_at, updated_at)
VALUES (
  2114271637365678081,
  'apifox_wf_test_01',
  '测试绑定流',
  '联调测试用',
  '{"inputs":[],"nodes":[],"edges":[]}',
  'active',
  CURRENT_TIMESTAMP,
  CURRENT_TIMESTAMP
)
ON CONFLICT (id) DO NOTHING;
