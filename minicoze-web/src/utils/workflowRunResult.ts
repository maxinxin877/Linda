export type WorkflowVisualStatus =
  | "idle"
  | "pending"
  | "running"
  | "success"
  | "failed"
  | "skipped";

export type WorkflowRunNodeResult = {
  id: string;
  nodeId: string;
  nodeType?: string;
  seq?: number;
  /** 循环体每轮记录：1 起；主流程节点为 undefined */
  iteration?: number;
  from: string[];
  status?: string;
  durationMs?: number;
  startedAt?: string;
  endedAt?: string;
  hasInput: boolean;
  input?: unknown;
  hasOutput: boolean;
  output?: unknown;
  error?: unknown;
  raw: unknown;
};

export type WorkflowRunReport = {
  status?: string;
  durationMs?: number;
  promptTokens?: number;
  completionTokens?: number;
  totalTokens?: number;
  modelCalls?: number;
  nodeCount?: number;
  successNodes?: number;
  failedNodes?: number;
  skippedNodes?: number;
};

export type WorkflowRunResultView = {
  success?: boolean;
  errorMessage?: string;
  runId?: string;
  traceId?: string;
  failedNodeId?: string;
  primaryOutput: unknown;
  primaryField?: string;
  nodes: WorkflowRunNodeResult[];
  report: WorkflowRunReport;
};

export function getRunOutcome(
  summary: WorkflowRunResultView,
): "running" | "success" | "failed" {
  const status = summary.report.status?.toLowerCase();
  /*
   * 先看 status：运行中快照也带 success=false（后端只有 success 状态才置 true），
   * 按 success 优先判断会把运行中的工作流误标成失败。
   */
  if (status === "failed" || status === "error") return "failed";
  if (
    status === "pending" ||
    status === "queued" ||
    status === "running" ||
    status === "processing" ||
    status === "cancelling"
  ) {
    return "running";
  }
  if (status === "success" || status === "succeeded" || status === "completed") {
    return "success";
  }
  if (summary.success === false) return "failed";
  if (summary.success === true) return "success";
  if (summary.primaryOutput !== undefined && summary.primaryOutput !== null) {
    return "success";
  }
  return "running";
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}

function findField(
  record: Record<string, unknown>,
  keys: string[],
): { key: string; value: unknown } | undefined {
  for (const key of keys) {
    if (Object.prototype.hasOwnProperty.call(record, key)) {
      return { key, value: record[key] };
    }
  }

  return undefined;
}

function readNumber(value: unknown): number | undefined {
  if (typeof value === "number" && Number.isFinite(value)) return value;
  if (typeof value === "string" && value.trim() !== "") {
    const parsed = Number(value);
    return Number.isFinite(parsed) ? parsed : undefined;
  }
  return undefined;
}

function readString(value: unknown): string | undefined {
  return typeof value === "string" && value.trim() ? value : undefined;
}

function unwrapPrimaryOutput(value: unknown): unknown {
  if (!isRecord(value)) return value;

  const keys = Object.keys(value);
  if (keys.length === 1) {
    const key = keys[0];
    if (
      (key === "text" || key === "result" || key === "output") &&
      typeof value[key] === "string"
    ) {
      return value[key];
    }
  }

  return value;
}

export function normalizeWorkflowNodeStatus(
  status: string | null | undefined,
): WorkflowVisualStatus {
  const normalized = status?.toLowerCase();
  if (normalized === "pending") return "pending";
  if (normalized === "running" || normalized === "processing") return "running";
  if (normalized === "success" || normalized === "succeeded" || normalized === "completed") {
    return "success";
  }
  if (normalized === "failed" || normalized === "error") return "failed";
  if (normalized === "skipped") return "skipped";
  return "idle";
}

function readNodeResults(value: unknown): WorkflowRunNodeResult[] {
  if (!Array.isArray(value)) return [];

  return value.map((item, index): WorkflowRunNodeResult => {
    if (!isRecord(item)) {
      return {
        id: `node-${index + 1}`,
        nodeId: `node-${index + 1}`,
        from: [],
        hasInput: false,
        hasOutput: false,
        raw: item,
      };
    }

    const nodeId = findField(item, ["nodeId", "id"]);
    const nodeType = findField(item, ["nodeType", "type"]);
    const status = findField(item, ["status"]);
    const input = findField(item, ["input", "inputs"]);
    const output = findField(item, ["output", "outputs", "result"]);
    const error = findField(item, ["error", "errorMessage"]);
    const seq = findField(item, ["seq"]);
    const iteration = findField(item, ["iteration"]);
    const from = findField(item, ["from"]);
    const duration = findField(item, ["durationMs", "elapsedMs"]);
    const startedAt = findField(item, ["startedAt"]);
    const endedAt = findField(item, ["endedAt"]);
    const rawId = nodeId === undefined ? `node-${index + 1}` : String(nodeId.value);
    const iterationValue =
      iteration === undefined ? undefined : readNumber(iteration.value);
    const id =
      iterationValue === undefined ? rawId : `${rawId}#${iterationValue}`;

    return {
      id,
      nodeId: id,
      nodeType: nodeType === undefined ? undefined : String(nodeType.value),
      seq: seq === undefined ? undefined : readNumber(seq.value),
      iteration: iterationValue,
      from: Array.isArray(from?.value)
        ? from.value.filter((source): source is string => typeof source === "string")
        : [],
      status: status === undefined ? undefined : String(status.value),
      durationMs: duration === undefined ? undefined : readNumber(duration.value),
      startedAt: startedAt === undefined ? undefined : readString(startedAt.value),
      endedAt: endedAt === undefined ? undefined : readString(endedAt.value),
      hasInput: input !== undefined,
      input: input?.value,
      hasOutput: output !== undefined,
      output: output?.value,
      error: error?.value,
      raw: item,
    };
  });
}

export function summarizeWorkflowRunResult(
  data: unknown,
): WorkflowRunResultView {
  if (!isRecord(data)) {
    return {
      primaryOutput: data,
      nodes: [],
      report: {},
    };
  }

  const primary = findField(data, [
    "result",
    "finalOutput",
    "finalResult",
    "answer",
  ]);
  const nodeField = findField(data, [
    "nodeResults",
    "nodeExecutions",
    "executions",
    "nodeStatuses",
  ]);
  const duration = findField(data, [
    "durationMs",
    "elapsedMs",
    "duration",
    "executionTime",
  ]);
  const usageField = findField(data, ["usage", "tokenUsage", "tokens"]);
  const usage = isRecord(usageField?.value) ? usageField.value : {};
  const nodes = readNodeResults(nodeField?.value).sort(
    (left, right) =>
      (left.seq ?? Number.MAX_SAFE_INTEGER) -
      (right.seq ?? Number.MAX_SAFE_INTEGER),
  );
  const hasNodeResults = Array.isArray(nodeField?.value);
  const nodeResultCount = Array.isArray(nodeField?.value)
    ? nodeField.value.length
    : undefined;
  const successNodes = nodes.filter(
    (node) => normalizeWorkflowNodeStatus(node.status) === "success",
  ).length;
  const failedNodes = nodes.filter(
    (node) => normalizeWorkflowNodeStatus(node.status) === "failed",
  ).length;
  const skippedNodes = nodes.filter(
    (node) => normalizeWorkflowNodeStatus(node.status) === "skipped",
  ).length;
  const runId = findField(data, ["runId"]);
  const status = findField(data, ["status"]);
  const failedNodeId = findField(data, ["failedNodeId"]);

  return {
    success: typeof data.success === "boolean" ? data.success : undefined,
    errorMessage: readString(data.errorMessage),
    runId: runId === undefined ? undefined : String(runId.value),
    traceId: readString(data.traceId),
    failedNodeId:
      failedNodeId === undefined || failedNodeId.value === null
        ? undefined
        : String(failedNodeId.value),
    primaryOutput: unwrapPrimaryOutput(primary?.value),
    primaryField: primary?.key,
    nodes,
    report: {
      status: status === undefined ? undefined : String(status.value),
      durationMs: duration === undefined ? undefined : readNumber(duration.value),
      promptTokens: readNumber(
        findField(usage, ["promptTokens", "inputTokens"])?.value,
      ),
      completionTokens: readNumber(
        findField(usage, ["completionTokens", "outputTokens"])?.value,
      ),
      totalTokens: readNumber(findField(usage, ["totalTokens"])?.value),
      modelCalls: readNumber(findField(usage, ["modelCalls"])?.value),
      nodeCount: nodeResultCount,
      successNodes: hasNodeResults ? successNodes : undefined,
      failedNodes: hasNodeResults ? failedNodes : undefined,
      skippedNodes: hasNodeResults ? skippedNodes : undefined,
    },
  };
}
