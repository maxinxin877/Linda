import assert from 'node:assert/strict'
import {
  deserializeWorkflow,
  serializeWorkflow,
} from '../src/utils/workflowSerializer.ts'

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
}`

const imported = deserializeWorkflow(backendExample)
const runtimeNodes = imported.definition.nodes.map((node) => ({
  ...node,
  selected: true,
  dragging: false,
  measured: { width: 120, height: 48 },
}))

const exported = JSON.parse(
  serializeWorkflow(
    runtimeNodes,
    imported.definition.edges,
    imported.name,
    imported.code,
    imported.description,
  ),
)

assert.equal(exported.description, '包含完整节点数据结构')
assert.deepEqual(Object.keys(exported.definition).sort(), ['edges', 'nodes'])
assert.equal(exported.definition.nodes.length, 4)
assert.deepEqual(
  Object.keys(exported.definition.nodes[0]).sort(),
  ['data', 'id', 'position', 'type'],
)
assert.deepEqual(
  Object.keys(exported.definition.edges[0]).sort(),
  ['id', 'source', 'target'],
)
assert.equal(
  exported.definition.nodes[1].data.userPrompt,
  '{{start_node.city}}的天气如何？请简短回答。',
)
assert.equal(
  exported.definition.nodes[2].data.inputs[0].value,
  '{{start_node.city}}',
)
assert.equal(
  exported.definition.nodes[3].data.outputs[0].value,
  '{{plugin_node.output}}',
)

const roundTripped = deserializeWorkflow(JSON.stringify(exported))
assert.deepEqual(roundTripped, imported)

const legacyImport = deserializeWorkflow(
  JSON.stringify({
    ...imported,
    description: undefined,
    definition: {
      ...imported.definition,
      nodes: imported.definition.nodes.map((node) =>
        node.type === 'llm'
          ? {
              ...node,
              data: {
                ...node.data,
                inputs: [
                  { name: 'legacy_input', value: '{{start_node.city}}' },
                ],
              },
            }
          : node,
      ),
    },
  }),
)

assert.equal(legacyImport.description, '')
assert.deepEqual(legacyImport.definition.nodes[1].data.inputs, [
  { name: 'legacy_input', value: '{{start_node.city}}' },
])

console.log('workflow serializer checks passed')
