import type { Edge, Node } from "@xyflow/react";

export type WorkflowNodeType =
  | "start"
  | "llm"
  | "knowledge"
  | "plugin"
  | "condition"
  | "http"
  | "assign"
  | "loop"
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
  kbId?: string;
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

export type HttpMethod = "GET" | "POST" | "PUT" | "PATCH" | "DELETE";

export type HttpHeaderPair = {
  name: string;
  value: string;
};

/** 与后端 HttpNodeExecutor 的 data 契约一致：url/method/headers/body/timeoutMs/allowNon2xx */
export type HttpNodeData = {
  label?: string;
  url: string;
  method: HttpMethod;
  headers: HttpHeaderPair[];
  body: string;
  timeoutMs: number;
  allowNon2xx: boolean;
};

export type AssignmentPair = {
  name: string;
  value: string;
};

/** 与后端 AssignNodeExecutor 的 data 契约一致：值一律按字符串处理 */
export type AssignNodeData = {
  label?: string;
  assignments: AssignmentPair[];
};

export type LoopMode = "array" | "count";

/**
 * 循环节点：循环体是画布 nodes 里的普通节点，用 bodyNode 记 id（后端契约）。
 * items 是变量引用或 JSON 数组文本；count 只在次数模式下有效。
 */
export type LoopNodeData = {
  label?: string;
  mode: LoopMode;
  items: string;
  count: number;
  bodyNode?: string;
  /** 循环体内引用当前项的变量名，后端默认 item */
  itemVar?: string;
  maxIterations?: number;
  onItemError?: "fail" | "continue";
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
export type WorkflowHttpNode = Node<HttpNodeData, "http">;
export type WorkflowAssignNode = Node<AssignNodeData, "assign">;
export type WorkflowLoopNode = Node<LoopNodeData, "loop">;

export type WorkflowNode =
  | WorkflowStartNode
  | WorkflowLlmNode
  | WorkflowKnowledgeNode
  | WorkflowPluginNode
  | WorkflowConditionNode
  | WorkflowHttpNode
  | WorkflowAssignNode
  | WorkflowLoopNode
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
