import type {
  WorkflowEdge,
  WorkflowInputBinding,
  WorkflowInputField,
  WorkflowNode,
  WorkflowNodeData,
  WorkflowNodeType,
  WorkflowOutputField,
  WorkflowPayload,
} from '../types/workflow'

export type WorkflowSnapshot = WorkflowPayload

export function generateWorkflowCode(): string {
  return `flow_${Date.now()}`
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null
}

function readString(
  value: unknown,
  field: string,
  context: string,
): string {
  if (typeof value !== 'string') {
    throw new Error(`${context}.${field} 必须是字符串`)
  }

  return value
}

function readOptionalString(
  value: unknown,
  field: string,
  context: string,
): string | undefined {
  if (value === undefined) {
    return undefined
  }

  return readString(value, field, context)
}

function normalizeInputFields(
  value: unknown,
  context: string,
): WorkflowInputField[] {
  if (!Array.isArray(value)) {
    throw new Error(`${context} 必须是数组`)
  }

  return value.map((item, index) => {
    const itemContext = `${context}[${index}]`

    if (!isRecord(item)) {
      throw new Error(`${itemContext} 必须是对象`)
    }

    const required = item.required ?? false

    if (typeof required !== 'boolean') {
      throw new Error(`${itemContext}.required 必须是布尔值`)
    }

    return {
      ...item,
      name: readString(item.name, 'name', itemContext),
      type: readOptionalString(item.type, 'type', itemContext) ?? 'string',
      required,
      description:
        readOptionalString(item.description, 'description', itemContext) ??
        '',
    }
  })
}

function normalizeInputBindings(
  value: unknown,
  context: string,
): WorkflowInputBinding[] {
  if (!Array.isArray(value)) {
    throw new Error(`${context} 必须是数组`)
  }

  return value.map((item, index) => {
    const itemContext = `${context}[${index}]`

    if (!isRecord(item)) {
      throw new Error(`${itemContext} 必须是对象`)
    }

    return {
      ...item,
      name: readString(item.name, 'name', itemContext),
      value: readOptionalString(item.value, 'value', itemContext) ?? '',
    }
  })
}

function normalizeOutputFields(
  value: unknown,
  context: string,
): WorkflowOutputField[] {
  if (!Array.isArray(value)) {
    throw new Error(`${context} 必须是数组`)
  }

  return value.map((item, index) => {
    const itemContext = `${context}[${index}]`

    if (!isRecord(item)) {
      throw new Error(`${itemContext} 必须是对象`)
    }

    return {
      ...item,
      name: readString(item.name, 'name', itemContext),
      type: readOptionalString(item.type, 'type', itemContext),
      value: readOptionalString(item.value, 'value', itemContext),
    }
  })
}

function normalizeNodeData(
  type: WorkflowNodeType,
  value: unknown,
  context: string,
): WorkflowNodeData {
  if (!isRecord(value)) {
    throw new Error(`${context}.data 必须是对象`)
  }

  switch (type) {
    case 'start':
      return {
        ...value,
        inputs:
          value.inputs === undefined
            ? []
            : normalizeInputFields(value.inputs, `${context}.data.inputs`),
      }

    case 'llm':
      return {
        ...value,
        model:
          readOptionalString(value.model, 'model', `${context}.data`) ?? '',
        systemPrompt:
          readOptionalString(
            value.systemPrompt,
            'systemPrompt',
            `${context}.data`,
          ) ?? '',
        userPrompt:
          readOptionalString(
            value.userPrompt,
            'userPrompt',
            `${context}.data`,
          ) ?? '',
        outputs:
          value.outputs === undefined
            ? [{ name: 'output', type: 'string' }]
            : normalizeOutputFields(
                value.outputs,
                `${context}.data.outputs`,
              ),
        ...(value.inputs === undefined
          ? {}
          : {
              inputs: normalizeInputBindings(
                value.inputs,
                `${context}.data.inputs`,
              ),
            }),
      }

    case 'plugin':
      return {
        ...value,
        toolName:
          readOptionalString(
            value.toolName,
            'toolName',
            `${context}.data`,
          ) ?? '',
        inputs:
          value.inputs === undefined
            ? []
            : normalizeInputBindings(
                value.inputs,
                `${context}.data.inputs`,
              ),
        outputs:
          value.outputs === undefined
            ? [{ name: 'output', type: 'object' }]
            : normalizeOutputFields(
                value.outputs,
                `${context}.data.outputs`,
              ),
      }

    case 'end':
      return {
        ...value,
        outputs:
          value.outputs === undefined
            ? [{ name: 'result', value: '' }]
            : normalizeOutputFields(
                value.outputs,
                `${context}.data.outputs`,
              ),
      }

    case 'knowledge':
      return {
        ...value,
        query:
          readOptionalString(
            value.query,
            'query',
            `${context}.data`,
          ) ?? '',
        ...(value.inputs === undefined
          ? {}
          : {
              inputs: normalizeInputBindings(
                value.inputs,
                `${context}.data.inputs`,
              ),
            }),
        ...(value.outputs === undefined
          ? {}
          : {
              outputs: normalizeOutputFields(
                value.outputs,
                `${context}.data.outputs`,
              ),
            }),
      }
  }
}

function isWorkflowNodeType(value: string): value is WorkflowNodeType {
  return (
    value === 'start' ||
    value === 'llm' ||
    value === 'plugin' ||
    value === 'end' ||
    value === 'knowledge'
  )
}

function normalizeNode(value: unknown, index: number): WorkflowNode {
  const context = `definition.nodes[${index}]`

  if (!isRecord(value)) {
    throw new Error(`${context} 必须是对象`)
  }

  const id = readString(value.id, 'id', context)
  const rawType = readString(value.type, 'type', context)

  if (!isWorkflowNodeType(rawType)) {
    throw new Error(`${context}.type 不支持节点类型 "${rawType}"`)
  }

  if (!isRecord(value.position)) {
    throw new Error(`${context}.position 必须是对象`)
  }

  const { x, y } = value.position

  if (
    typeof x !== 'number' ||
    !Number.isFinite(x) ||
    typeof y !== 'number' ||
    !Number.isFinite(y)
  ) {
    throw new Error(`${context}.position 必须包含数字 x 和 y`)
  }

  return {
    id,
    type: rawType,
    position: { x, y },
    data: normalizeNodeData(rawType, value.data, context),
  } as WorkflowNode
}

function normalizeEdge(value: unknown, index: number): WorkflowEdge {
  const context = `definition.edges[${index}]`

  if (!isRecord(value)) {
    throw new Error(`${context} 必须是对象`)
  }

  return {
    id: readString(value.id, 'id', context),
    source: readString(value.source, 'source', context),
    target: readString(value.target, 'target', context),
  }
}

export function serializeWorkflow(
  nodes: WorkflowNode[],
  edges: WorkflowEdge[],
  workflowName: string,
  workflowCode: string,
  workflowDescription = '',
): string {
  const snapshot: WorkflowSnapshot = {
    name: workflowName,
    code: workflowCode,
    description: workflowDescription,
    definition: {
      nodes: nodes.map(({ id, type, position, data }) => ({
        id,
        type,
        position: {
          x: position.x,
          y: position.y,
        },
        data,
      })) as WorkflowNode[],
      edges: edges.map(({ id, source, target }) => ({
        id,
        source,
        target,
      })),
    },
  }

  return JSON.stringify(snapshot, null, 2)
}

export function deserializeWorkflow(json: string): WorkflowSnapshot {
  const parsed: unknown = JSON.parse(json)

  if (!isRecord(parsed)) {
    throw new Error('工作流 JSON 格式不正确')
  }

  const name = readString(parsed.name, 'name', '工作流')
  const code = readString(parsed.code, 'code', '工作流')
  const description =
    readOptionalString(parsed.description, 'description', '工作流') ?? ''

  if (!isRecord(parsed.definition)) {
    throw new Error('definition 必须是对象')
  }

  const { nodes, edges } = parsed.definition

  if (!Array.isArray(nodes) || !Array.isArray(edges)) {
    throw new Error('definition 必须包含 nodes 和 edges 数组')
  }

  return {
    name,
    code,
    description,
    definition: {
      nodes: nodes.map(normalizeNode),
      edges: edges.map(normalizeEdge),
    },
  }
}
