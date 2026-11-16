import type { Edge, Node } from "@xyflow/react";

export type WorkflowNodeType =
  | "start"
  | "llm"
  | "knowledge"
  | "plugin"
  | "condition"
  | "http"
  | "assign"
  | "end";

export type WorkflowInputField = {
  name: string;
  type: string;
  required: boolean;
  description?: string;
};

export type WorkflowInputBinding = {
  name: string;
  value: string;
};

export type WorkflowOutputField = {
  name: string;
  type?: string;
  value?: string;
};

/**
 * 新建画布预置的「引导节点」标记（目前只有开始/结束两个）。
 *
 * 这类节点是 DAG 的固定端点：可以拖动调整位置，但不允许删除 ——
 * 删掉之后画布上就没有输入起点/输出终点，用户再怎么连也拼不出能跑的链路。
 *
 * 标记放在 data 里而不是 Node 顶层的 deletable 字段，是因为序列化只保留
 * data（顶层 deletable 会在「保存 → 重新打开」的往返里丢掉，重开后又能删了）。
 */
export type PinnableNodeData = {
  pinned?: boolean;
};

export type StartNodeData = PinnableNodeData & {
  label?: string;
  inputs: WorkflowInputField[];
};

export type LlmNodeData = {
  label?: string;
  /**
   * 模型配置 ID（model_config.id）。
   *
   * 后端 LlmNodeExecutor 用它调 ModelGatewayService 取凭据，
   * 缺了会直接报「LLM节点未配置模型ID」。这是必填项。
   */
  modelConfigId?: string;
  /** 模型名，仅用于节点展示；后端实际用的是 modelConfigId 对应的 modelName */
  model: string;
  systemPrompt: string;
  userPrompt: string;
  outputs: WorkflowOutputField[];
  // Kept so workflows saved by the previous editor do not lose their input bindings.
  inputs?: WorkflowInputBinding[];
};

export type PluginNodeData = {
  label?: string;
  toolName: string;
  inputs: WorkflowInputBinding[];
  outputs: WorkflowOutputField[];
  /** 插件提供图标 URL 时优先展示；当前后端节点定义未默认下发该字段。 */
  iconUrl?: string;
};

export type EndNodeData = PinnableNodeData & {
  label?: string;
  outputs: WorkflowOutputField[];
};

export type KnowledgeNodeData = {
  label?: string;
  kbId?: number;
  query: string;
  topK?: number;
  minScore?: number;
  inputs?: WorkflowInputBinding[];
  outputs?: WorkflowOutputField[];
};

export type ConditionOperator = "contains" | "equals" | "notEmpty" | "gt" | "lt";

export type ConditionNodeData = {
  label?: string;
  left: string;
  op: ConditionOperator;
  right: string;
};

/** 尚未开放配置契约的节点仅保留原始数据。 */
export type PlaceholderNodeData = {
  label?: string;
  [key: string]: unknown;
};

export type WorkflowStartNode = Node<StartNodeData, "start">;
export type WorkflowLlmNode = Node<LlmNodeData, "llm">;
export type WorkflowPluginNode = Node<PluginNodeData, "plugin">;
export type WorkflowEndNode = Node<EndNodeData, "end">;
export type WorkflowKnowledgeNode = Node<KnowledgeNodeData, "knowledge">;
export type WorkflowConditionNode = Node<ConditionNodeData, "condition">;
export type WorkflowHttpNode = Node<PlaceholderNodeData, "http">;
export type WorkflowAssignNode = Node<PlaceholderNodeData, "assign">;

export type WorkflowNode =
  | WorkflowStartNode
  | WorkflowLlmNode
  | WorkflowKnowledgeNode
  | WorkflowPluginNode
  | WorkflowConditionNode
  | WorkflowHttpNode
  | WorkflowAssignNode
  | WorkflowEndNode;

export type WorkflowNodeData = WorkflowNode["data"];
export type WorkflowEdge = Edge;

export type WorkflowDefinition = {
  nodes: WorkflowNode[];
  edges: WorkflowEdge[];
};

export type WorkflowMetadata = {
  workflowId: string;
  name: string;
  code: string;
  description: string;
  status?: string;
  createdAt?: string;
  updatedAt?: string;
};

export type WorkflowSummary = WorkflowMetadata & {
  definition?: WorkflowDefinition;
};

export type WorkflowRecord = WorkflowMetadata & {
  definition: WorkflowDefinition;
};

export type WorkflowListData = {
  list: WorkflowSummary[];
  total?: number;
};

export type WorkflowCreatePayload = {
  name: string;
  code: string;
  description: string;
  definition: WorkflowDefinition;
};

export type WorkflowUpdatePayload = {
  name: string;
  description: string;
  definition: WorkflowDefinition;
  status: string;
};

export type RunWorkflowPayload = {
  workflowId: string;
  toolCallId: string;
  inputParams: Record<string, unknown>;
};

export type WorkflowRunResponse = {
  data: unknown;
  traceId?: string;
  /** 运行详情接口不可用时保留 POST 执行结果，仅标记详情缺失。 */
  detailError?: string;
};

export type WorkflowRunResultState =
  | { status: "running"; data?: unknown; traceId?: string; detailError?: string }
  | { status: "success"; data: unknown; traceId?: string; detailError?: string }
  | {
      status: "error";
      error: string;
      data?: unknown;
      traceId?: string;
      detailError?: string;
    };

export type ApiResponse<T> = {
  code: number;
  message: string;
  data: T;
  traceId?: string;
};
