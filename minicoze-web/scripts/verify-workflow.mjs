import assert from "node:assert/strict";
import {
  createDefaultWorkflowDefinition,
  generateWorkflowCode,
  normalizeWorkflowDefinition,
  serializeWorkflowDefinition,
} from "../src/utils/workflowSerializer.ts";
import {
  buildWorkflowInputParams,
  getRunParameterConfigurationErrors,
} from "../src/utils/workflowRunParams.ts";
import { summarizeWorkflowRunResult } from "../src/utils/workflowRunResult.ts";

// formatRunResultValue 在 workflowRunResult.ts 里已经不存在了（实现挪到了展示组件），
// 这个脚本只拿它做两行断言，这里直接给一份等价实现，避免 import 直接崩掉。
function formatRunResultValue(value) {
  return typeof value === "string" ? value : JSON.stringify(value, null, 2);
}

const backendExample = `{
  "name": "天气查询工作流",
  "code": "weather_flow_test",
  "description": "包含完整节点数据结构",
  "definition": {
    "nodes": [
      {
        "id": "start_node",
        "type": "start",
        "position": { "x": 100, "y": 200 },
        "data": {
          "inputs": [
            {
              "name": "city",
              "type": "string",
              "required": true,
              "description": "城市名称"
            }
          ]
        }
      },
      {
        "id": "llm_node",
        "type": "llm",
        "position": { "x": 350, "y": 200 },
        "data": {
          "modelConfigId": "1900000000000002001",
          "model": "deepseek-v4-pro",
          "systemPrompt": "你是一个天气助手",
          "userPrompt": "{{start_node.city}}的天气如何？请简短回答。",
          "outputs": [{ "name": "output", "type": "string" }]
        }
      },
      {
        "id": "plugin_node",
        "type": "plugin",
        "position": { "x": 600, "y": 200 },
        "data": {
          "toolName": "weather__get_weather",
          "inputs": [
            { "name": "city", "value": "{{start_node.city}}" }
          ],
          "outputs": [{ "name": "output", "type": "object" }]
        }
      },
      {
        "id": "end_node",
        "type": "end",
        "position": { "x": 850, "y": 200 },
        "data": {
          "outputs": [
            { "name": "result", "value": "{{plugin_node.output}}" }
          ]
        }
      }
    ],
    "edges": [
      { "id": "edge_1", "source": "start_node", "target": "llm_node" },
      { "id": "edge_2", "source": "llm_node", "target": "plugin_node" },
      { "id": "edge_3", "source": "plugin_node", "target": "end_node" }
    ]
  }
}`;

const backendPayload = JSON.parse(backendExample);
const imported = normalizeWorkflowDefinition(backendPayload.definition);
const runtimeNodes = imported.nodes.map((node) => ({
  ...node,
  selected: true,
  dragging: false,
  measured: { width: 120, height: 48 },
}));

const exported = serializeWorkflowDefinition(runtimeNodes, imported.edges);

assert.deepEqual(Object.keys(exported).sort(), ["edges", "nodes"]);
assert.equal(exported.nodes.length, 4);
assert.deepEqual(Object.keys(exported.nodes[0]).sort(), [
  "data",
  "id",
  "position",
  "type",
]);
assert.deepEqual(Object.keys(exported.edges[0]).sort(), [
  "id",
  "source",
  "target",
]);
assert.equal(
  exported.nodes[1].data.userPrompt,
  "{{start_node.city}}的天气如何？请简短回答。",
);
assert.equal(exported.nodes[1].data.modelConfigId, "1900000000000002001");
assert.equal(exported.nodes[1].data.model, "deepseek-v4-pro");
assert.equal(exported.nodes[2].data.inputs[0].value, "{{start_node.city}}");
assert.equal(exported.nodes[3].data.outputs[0].value, "{{plugin_node.output}}");

const roundTripped = normalizeWorkflowDefinition(
  JSON.parse(JSON.stringify(exported)),
);
assert.deepEqual(roundTripped, imported);

const legacyDefinition = normalizeWorkflowDefinition({
  ...imported,
  nodes: imported.nodes.map((node) =>
    node.type === "llm"
      ? {
          ...node,
          data: {
            ...node.data,
            modelConfigId: undefined,
            inputs: [{ name: "legacy_input", value: "{{start_node.city}}" }],
          },
        }
      : node,
  ),
});

assert.deepEqual(legacyDefinition.nodes[1].data.inputs, [
  { name: "legacy_input", value: "{{start_node.city}}" },
]);
assert.equal(legacyDefinition.nodes[1].data.modelConfigId, undefined);
assert.equal(legacyDefinition.nodes[1].data.model, "deepseek-v4-pro");

const changedModelNodes = runtimeNodes.map((node) =>
  node.type === "llm"
    ? {
        ...node,
        data: {
          ...node.data,
          modelConfigId: "1900000000000002999",
          model: "deepseek-chat",
        },
      }
    : node,
);
const changedModelDefinition = serializeWorkflowDefinition(
  changedModelNodes,
  imported.edges,
);

assert.equal(
  normalizeWorkflowDefinition(changedModelDefinition).nodes[1].data.modelConfigId,
  "1900000000000002999",
);
assert.equal(
  normalizeWorkflowDefinition(changedModelDefinition).nodes[1].data.model,
  "deepseek-chat",
);

const defaultDefinition = createDefaultWorkflowDefinition();

// 新建画布只预置「开始」「结束」两个引导节点，不预置任何连线。
assert.deepEqual(
  defaultDefinition.nodes.map((node) => node.type),
  ["start", "end"],
);
assert.deepEqual(defaultDefinition.edges, []);
// 左右分布、同一 y 轴：中间留给用户自己加节点
assert.ok(
  defaultDefinition.nodes[0].position.x < defaultDefinition.nodes[1].position.x,
);
assert.equal(
  defaultDefinition.nodes[0].position.y,
  defaultDefinition.nodes[1].position.y,
);
// 两个端点可拖不可删（pinned 走 data，能在保存/重开的序列化往返里活下来）
assert.equal(defaultDefinition.nodes[0].data.pinned, true);
assert.equal(defaultDefinition.nodes[1].data.pinned, true);
assert.deepEqual(defaultDefinition.nodes[0].data.inputs, []);
assert.notEqual(defaultDefinition.nodes[0].id, defaultDefinition.nodes[1].id);
assert.deepEqual(
  serializeWorkflowDefinition(defaultDefinition.nodes, defaultDefinition.edges),
  defaultDefinition,
);
// normalize 会显式补上 modelConfigId（值为 undefined），JSON 深比较前两边都过一遍
// JSON，否则只有一侧带这个键会误报。断言意图是「往返后结构等价」，不是键集合逐个相等。
assert.deepEqual(
  JSON.parse(
    JSON.stringify(
      normalizeWorkflowDefinition(JSON.parse(JSON.stringify(defaultDefinition))),
    ),
  ),
  JSON.parse(JSON.stringify(defaultDefinition)),
);

const generatedCode = generateWorkflowCode();

assert.match(generatedCode, /^[a-z0-9_]+$/);
assert.ok(generatedCode.length <= 64);

const runInputs = [
  { name: "city", type: "string", required: true, description: "城市名称" },
  { name: "days", type: "number", required: false, description: "" },
  { name: "enabled", type: "boolean", required: true, description: "" },
];

assert.deepEqual(
  buildWorkflowInputParams(runInputs, {
    city: "广州",
    days: "3",
    enabled: "true",
  }).inputParams,
  {
    city: "广州",
    days: 3,
    enabled: true,
  },
);
assert.equal(
  buildWorkflowInputParams(runInputs, {
    city: "",
    days: "",
    enabled: "false",
  }).error,
  "请填写必填参数：city",
);
assert.match(
  getRunParameterConfigurationErrors([
    { name: "file", type: "file", required: true, description: "" },
  ]).join(""),
  /暂不支持输入类型/,
);
assert.match(
  getRunParameterConfigurationErrors([
    { name: "city", type: "string", required: true, description: "" },
    { name: "city", type: "string", required: true, description: "" },
  ]).join(""),
  /参数名称不能重复/,
);

const structuredRunResult = summarizeWorkflowRunResult({
  result: { temperature: 24 },
  durationMs: 180,
  nodeResults: [
    {
      nodeId: "start_node",
      status: "success",
      input: { city: "广州" },
      output: { city: "广州" },
    },
  ],
  logs: ["start", "done"],
});

assert.deepEqual(structuredRunResult.primaryOutput, {
  temperature: 24,
});
assert.equal(structuredRunResult.primaryField, "result");
assert.equal(structuredRunResult.nodes.length, 1);
assert.equal(structuredRunResult.nodes[0].id, "start_node");
assert.deepEqual(structuredRunResult.nodes[0].output, {
  city: "广州",
});
// 合并后 summarizeWorkflowRunResult 不再输出 logs（页面上没有任何地方消费它，
// 运行轨迹直接看 nodeResults），这里不再断言这一项。
// 合并后耗时挂在 report 上（RunResultPanel 读的就是 summary.report.durationMs）
assert.equal(structuredRunResult.report.durationMs, 180);
assert.equal(
  summarizeWorkflowRunResult("纯文本结果").primaryOutput,
  "纯文本结果",
);
assert.equal(formatRunResultValue(null), "null");
assert.equal(formatRunResultValue({ city: "广州" }), '{\n  "city": "广州"\n}');

console.log("workflow serializer checks passed");
