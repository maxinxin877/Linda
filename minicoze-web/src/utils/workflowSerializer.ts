import type {
  WorkflowEdge,
  WorkflowDefinition,
  WorkflowInputBinding,
  WorkflowInputField,
  WorkflowNode,
  WorkflowNodeData,
  WorkflowNodeType,
  WorkflowOutputField,
} from "../types/workflow";

export function generateWorkflowCode(): string {
  const randomPart = globalThis.crypto
    .getRandomValues(new Uint32Array(1))[0]
    .toString(36)
    .slice(0, 7);
  const code = `flow_${Date.now()}_${randomPart}`;

  if (!/^[a-z0-9_]+$/.test(code) || code.length > 64) {
    throw new Error("生成的工作流 code 不符合后端格式要求");
  }

  return code;
}

export function createDefaultWorkflowDefinition(): WorkflowDefinition {
  return {
    nodes: [
      {
        id: "node_1",
        type: "start",
        position: { x: 100, y: 200 },
        data: {
          inputs: [
            {
              name: "input",
              type: "string",
              required: true,
              description: "用户输入",
            },
          ],
        },
      },
      {
        id: "node_2",
        type: "llm",
        position: { x: 350, y: 200 },
        data: {
          model: "deepseek-v4-pro",
          systemPrompt: "你是一个工作流助手",
          userPrompt: "{{node_1.input}}",
          outputs: [{ name: "output", type: "string" }],
        },
      },
      {
        id: "node_3",
        type: "end",
        position: { x: 600, y: 200 },
        data: {
          outputs: [
            {
              name: "result",
              value: "{{node_2.output}}",
            },
          ],
        },
      },
    ],
    edges: [
      {
        id: "edge_1",
        source: "node_1",
        target: "node_2",
      },
      {
        id: "edge_2",
        source: "node_2",
        target: "node_3",
      },
    ],
  };
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null;
}

function readString(value: unknown, field: string, context: string): string {
  if (typeof value !== "string") {
    throw new Error(`${context}.${field} 必须是字符串`);
  }

  return value;
}

function readOptionalString(
  value: unknown,
  field: string,
  context: string,
): string | undefined {
  if (value === undefined) {
    return undefined;
  }

  return readString(value, field, context);
}

function normalizeInputFields(
  value: unknown,
  context: string,
): WorkflowInputField[] {
  if (!Array.isArray(value)) {
    throw new Error(`${context} 必须是数组`);
  }

  return value.map((item, index) => {
    const itemContext = `${context}[${index}]`;

    if (!isRecord(item)) {
      throw new Error(`${itemContext} 必须是对象`);
    }

    const required = item.required ?? false;

    if (typeof required !== "boolean") {
      throw new Error(`${itemContext}.required 必须是布尔值`);
    }

    return {
      ...item,
      name: readString(item.name, "name", itemContext),
      type: readOptionalString(item.type, "type", itemContext) ?? "string",
      required,
      description:
        readOptionalString(item.description, "description", itemContext) ?? "",
    };
  });
}

function normalizeInputBindings(
  value: unknown,
  context: string,
): WorkflowInputBinding[] {
  if (!Array.isArray(value)) {
    throw new Error(`${context} 必须是数组`);
  }

  return value.map((item, index) => {
    const itemContext = `${context}[${index}]`;

    if (!isRecord(item)) {
      throw new Error(`${itemContext} 必须是对象`);
    }

    return {
      ...item,
      name: readString(item.name, "name", itemContext),
      value: readOptionalString(item.value, "value", itemContext) ?? "",
    };
  });
}

function normalizeOutputFields(
  value: unknown,
  context: string,
): WorkflowOutputField[] {
  if (!Array.isArray(value)) {
    throw new Error(`${context} 必须是数组`);
  }

  return value.map((item, index) => {
    const itemContext = `${context}[${index}]`;

    if (!isRecord(item)) {
      throw new Error(`${itemContext} 必须是对象`);
    }

    const type = readOptionalString(item.type, "type", itemContext);
    const outputValue = readOptionalString(item.value, "value", itemContext);

    return {
      ...item,
      name: readString(item.name, "name", itemContext),
      ...(type === undefined ? {} : { type }),
      ...(outputValue === undefined ? {} : { value: outputValue }),
    };
  });
}

function normalizeNodeData(
  type: WorkflowNodeType,
  value: unknown,
  context: string,
): WorkflowNodeData {
  if (!isRecord(value)) {
    throw new Error(`${context}.data 必须是对象`);
  }

  switch (type) {
    case "start":
      return {
        ...value,
        inputs:
          value.inputs === undefined
            ? []
            : normalizeInputFields(value.inputs, `${context}.data.inputs`),
      };

    case "llm":
      return {
        ...value,
        /*
         * modelConfigId 必须显式透传。
         * 后端 LlmNodeExecutor 缺它直接报错，而这里如果只做白名单式重建，
         * 字段会在「保存 → 重新打开」的往返里悄悄丢掉 —— 表现就是
         * 明明选过模型，运行仍然报「未配置模型ID」。
         */
        modelConfigId:
          readOptionalString(
            value.modelConfigId,
            "modelConfigId",
            `${context}.data`,
          ) ?? undefined,
        model:
          readOptionalString(value.model, "model", `${context}.data`) ?? "",
        systemPrompt:
          readOptionalString(
            value.systemPrompt,
            "systemPrompt",
            `${context}.data`,
          ) ?? "",
        userPrompt:
          readOptionalString(
            value.userPrompt,
            "userPrompt",
            `${context}.data`,
          ) ?? "",
        outputs:
          value.outputs === undefined
            ? [{ name: "output", type: "string" }]
            : normalizeOutputFields(value.outputs, `${context}.data.outputs`),
        ...(value.inputs === undefined
          ? {}
          : {
              inputs: normalizeInputBindings(
                value.inputs,
                `${context}.data.inputs`,
              ),
            }),
      };

    case "plugin":
      return {
        ...value,
        toolName:
          readOptionalString(value.toolName, "toolName", `${context}.data`) ??
          "",
        inputs:
          value.inputs === undefined
            ? []
            : normalizeInputBindings(value.inputs, `${context}.data.inputs`),
        outputs:
          value.outputs === undefined
            ? [{ name: "output", type: "object" }]
            : normalizeOutputFields(value.outputs, `${context}.data.outputs`),
      };

    case "end":
      return {
        ...value,
        outputs:
          value.outputs === undefined
            ? [{ name: "result", value: "" }]
            : normalizeOutputFields(value.outputs, `${context}.data.outputs`),
      };

    case "knowledge":
      return {
        ...value,
        query:
          readOptionalString(value.query, "query", `${context}.data`) ?? "",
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
      };
  }
}

function isWorkflowNodeType(value: string): value is WorkflowNodeType {
  return (
    value === "start" ||
    value === "llm" ||
    value === "plugin" ||
    value === "end" ||
    value === "knowledge"
  );
}

function normalizeNode(value: unknown, index: number): WorkflowNode {
  const context = `definition.nodes[${index}]`;

  if (!isRecord(value)) {
    throw new Error(`${context} 必须是对象`);
  }

  const id = readString(value.id, "id", context);
  const rawType = readString(value.type, "type", context);

  if (!isWorkflowNodeType(rawType)) {
    throw new Error(`${context}.type 不支持节点类型 "${rawType}"`);
  }

  if (!isRecord(value.position)) {
    throw new Error(`${context}.position 必须是对象`);
  }

  const { x, y } = value.position;

  if (
    typeof x !== "number" ||
    !Number.isFinite(x) ||
    typeof y !== "number" ||
    !Number.isFinite(y)
  ) {
    throw new Error(`${context}.position 必须包含数字 x 和 y`);
  }

  return {
    id,
    type: rawType,
    position: { x, y },
    data: normalizeNodeData(rawType, value.data, context),
  } as WorkflowNode;
}

function normalizeEdge(value: unknown, index: number): WorkflowEdge {
  const context = `definition.edges[${index}]`;

  if (!isRecord(value)) {
    throw new Error(`${context} 必须是对象`);
  }

  return {
    id: readString(value.id, "id", context),
    source: readString(value.source, "source", context),
    target: readString(value.target, "target", context),
  };
}

export function normalizeWorkflowDefinition(
  value: unknown,
): WorkflowDefinition {
  if (!isRecord(value)) {
    throw new Error("definition 必须是对象");
  }

  const { nodes, edges } = value;

  if (!Array.isArray(nodes) || !Array.isArray(edges)) {
    throw new Error("definition 必须包含 nodes 和 edges 数组");
  }

  return {
    nodes: nodes.map(normalizeNode),
    edges: edges.map(normalizeEdge),
  };
}

export function serializeWorkflowDefinition(
  nodes: WorkflowNode[],
  edges: WorkflowEdge[],
): WorkflowDefinition {
  return {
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
  };
}
