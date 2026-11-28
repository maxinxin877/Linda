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

/*
 * 新建画布预置的两个引导节点用固定 id。
 * 用固定值而不是 node-<时间戳>：这样「重新打开 / 重置」都能按 id 认出来，
 * 也避免和 addNode() 生成的 node-<时间戳> 撞车（撞了会造成同 id 双节点）。
 */
export const DEFAULT_START_NODE_ID = "node-start";
export const DEFAULT_END_NODE_ID = "node-end";

/* 画布坐标：节点宽 308px（editor.css），两者左右分开、同一 y 轴，中间留白给用户放节点 */
const DEFAULT_START_POSITION = { x: 140, y: 260 };
const DEFAULT_END_POSITION = { x: 900, y: 260 };

export function createDefaultWorkflowDefinition(): WorkflowDefinition {
  /*
   * 新建画布预置「开始」「结束」两个端点，不预置连线。
   *
   * 目的只是给一个视觉骨架：左边是输入起点、右边是输出终点，
   * 用户自己往中间拖 LLM / 插件 / 知识库 / 分支节点，再手动连线。
   *
   * 刻意不预置中间节点、不自动连线：预置链路会把 node_1/node_2/node_3 这类 id
   * 写死进 definition，用户按剧本再拖同名节点就会画出两个开始节点，运行直接被 40000 拦下。
   *
   * pinned: true 表示「可拖动、不可删除」——两个端点删掉画布就失去输入/输出，
   * 详见 types/workflow.ts 的 PinnableNodeData 注释。
   */
  return {
    nodes: [
      {
        id: DEFAULT_START_NODE_ID,
        type: "start",
        position: { ...DEFAULT_START_POSITION },
        data: { inputs: [], pinned: true },
      } as WorkflowNode,
      {
        id: DEFAULT_END_NODE_ID,
        type: "end",
        position: { ...DEFAULT_END_POSITION },
        data: { outputs: [{ name: "result", value: "" }], pinned: true },
      } as WorkflowNode,
    ],
    edges: [],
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

    case "condition": {
      const op = readOptionalString(value.op, "op", `${context}.data`) ?? "notEmpty";
      if (!["contains", "equals", "notEmpty", "gt", "lt"].includes(op)) {
        throw new Error(`${context}.data.op 不支持 "${op}"`);
      }
      return {
        ...value,
        left: readOptionalString(value.left, "left", `${context}.data`) ?? "",
        op: op as "contains" | "equals" | "notEmpty" | "gt" | "lt",
        right: readOptionalString(value.right, "right", `${context}.data`) ?? "",
      };
    }

    case "http": {
      const method =
        readOptionalString(value.method, "method", `${context}.data`) ?? "GET";
      if (!["GET", "POST", "PUT", "PATCH", "DELETE"].includes(method)) {
        throw new Error(`${context}.data.method 不支持 "${method}"`);
      }
      const rawHeaders = Array.isArray(value.headers) ? value.headers : [];
      const timeout =
        typeof value.timeoutMs === "number" && Number.isFinite(value.timeoutMs)
          ? value.timeoutMs
          : 20000;
      return {
        ...value,
        url: readOptionalString(value.url, "url", `${context}.data`) ?? "",
        method: method as "GET" | "POST" | "PUT" | "PATCH" | "DELETE",
        headers: rawHeaders.map((item, index) => {
          const record = isRecord(item) ? item : {};
          return {
            name:
              readOptionalString(
                record.name,
                `headers[${index}].name`,
                `${context}.data`,
              ) ?? "",
            value:
              readOptionalString(
                record.value,
                `headers[${index}].value`,
                `${context}.data`,
              ) ?? "",
          };
        }),
        body: readOptionalString(value.body, "body", `${context}.data`) ?? "",
        timeoutMs: timeout,
        allowNon2xx: value.allowNon2xx === true,
      };
    }

    case "assign": {
      const rawAssignments = Array.isArray(value.assignments)
        ? value.assignments
        : [];
      return {
        ...value,
        assignments: rawAssignments.map((item, index) => {
          const record = isRecord(item) ? item : {};
          return {
            name:
              readOptionalString(
                record.name,
                `assignments[${index}].name`,
                `${context}.data`,
              ) ?? "",
            value:
              readOptionalString(
                record.value,
                `assignments[${index}].value`,
                `${context}.data`,
              ) ?? "",
          };
        }),
      };
    }

    case "loop": {
      const mode =
        readOptionalString(value.mode, "mode", `${context}.data`) ?? "array";
      if (mode !== "array" && mode !== "count") {
        throw new Error(`${context}.data.mode 不支持 "${mode}"`);
      }
      const count =
        typeof value.count === "number" && Number.isFinite(value.count)
          ? value.count
          : 3;
      return {
        ...value,
        mode: mode as "array" | "count",
        items: readOptionalString(value.items, "items", `${context}.data`) ?? "",
        count,
        bodyNode:
          readOptionalString(value.bodyNode, "bodyNode", `${context}.data`) ?? undefined,
        ...(value.itemVar === undefined
          ? {}
          : { itemVar: readOptionalString(value.itemVar, "itemVar", `${context}.data`) }),
        ...(typeof value.maxIterations === "number"
          ? { maxIterations: value.maxIterations }
          : {}),
        ...(value.onItemError === "continue" || value.onItemError === "fail"
          ? { onItemError: value.onItemError }
          : {}),
      };
    }
  }
}

function isWorkflowNodeType(value: string): value is WorkflowNodeType {
  return (
    value === "start" ||
    value === "llm" ||
    value === "plugin" ||
    value === "end" ||
    value === "knowledge" ||
    value === "condition" ||
    value === "http" ||
    value === "assign" ||
    value === "loop"
  );
}

function normalizeNode(value: unknown, index: number): WorkflowNode {
  const context = `definition.nodes[${index}]`;

  if (!isRecord(value)) {
    throw new Error(`${context} 必须是对象`);
  }

  const id = readString(value.id, "id", context);
  const rawType = readString(value.type, "type", context);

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

  if (!isWorkflowNodeType(rawType)) {
    return {
      id,
      type: rawType,
      position: { x, y },
      data: isRecord(value.data) ? { ...value.data } : {},
    } as unknown as WorkflowNode;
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

  /*
   * sourceHandle / targetHandle 必须保留：condition 节点的出口分支
   * （"true"/"false"）全靠它，读回时丢掉会让条件分支静默退化为无条件边。
   */
  return {
    id: readString(value.id, "id", context),
    source: readString(value.source, "source", context),
    target: readString(value.target, "target", context),
    ...(value.sourceHandle === undefined ||
    value.sourceHandle === null ||
    value.sourceHandle === ""
      ? {}
      : {
          sourceHandle: readString(
            value.sourceHandle,
            "sourceHandle",
            context,
          ),
        }),
    ...(value.targetHandle === undefined ||
    value.targetHandle === null ||
    value.targetHandle === ""
      ? {}
      : {
          targetHandle: readString(
            value.targetHandle,
            "targetHandle",
            context,
          ),
        }),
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
    /*
     * edge 序列化保留 sourceHandle / targetHandle（React Flow 原生字段，
     * 与后端 CanvasGraphDTO.Edge 同名）：condition 节点的分支出口依赖
     * sourceHandle，序列化时丢掉会让后端把条件分支当无条件边执行。
     */
    edges: edges.map(({ id, source, target, sourceHandle, targetHandle }) => ({
      id,
      source,
      target,
      ...(sourceHandle ? { sourceHandle } : {}),
      ...(targetHandle ? { targetHandle } : {}),
    })),
  };
}
