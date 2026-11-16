import type {
  ApiResponse,
  RunWorkflowPayload,
  WorkflowCreatePayload,
  WorkflowListData,
  WorkflowMetadata,
  WorkflowRecord,
  WorkflowRunResponse,
  WorkflowSummary,
  WorkflowUpdatePayload,
} from "../types/workflow";
import { normalizeWorkflowDefinition } from "../utils/workflowSerializer";

const API_BASE_URL = (import.meta.env.VITE_API_BASE_URL ?? "/api").replace(
  /\/+$/,
  "",
);

export class WorkflowApiError extends Error {
  constructor(
    message: string,
    readonly code: number | undefined,
    readonly data: unknown,
    readonly traceId: string | undefined,
    readonly httpStatus: number,
  ) {
    super(message);
    this.name = "WorkflowApiError";
  }
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null;
}

function readString(value: unknown, field: string): string {
  if (typeof value !== "string") {
    throw new Error(`工作流接口响应缺少字符串字段 ${field}`);
  }

  return value;
}

function readOptionalString(value: unknown, field: string): string | undefined {
  if (value === undefined || value === null) {
    return undefined;
  }

  return readString(value, field);
}

function normalizeMetadata(value: unknown): WorkflowMetadata {
  if (!isRecord(value)) {
    throw new Error("工作流接口响应必须是对象");
  }

  const code = readString(value.code, "code");

  if (!/^[a-z0-9_]+$/.test(code) || code.length > 64) {
    throw new Error("工作流接口返回的 code 不符合格式要求");
  }

  return {
    workflowId: readString(value.workflowId, "workflowId"),
    name: readString(value.name, "name"),
    code,
    description: readOptionalString(value.description, "description") ?? "",
    status: readOptionalString(value.status, "status"),
    createdAt: readOptionalString(value.createdAt, "createdAt"),
    updatedAt: readOptionalString(value.updatedAt, "updatedAt"),
  };
}

function normalizeSummary(value: unknown): WorkflowSummary {
  const metadata = normalizeMetadata(value);

  if (!isRecord(value) || value.definition === undefined) {
    return metadata;
  }

  return {
    ...metadata,
    definition: normalizeWorkflowDefinition(value.definition),
  };
}

function normalizeRecord(value: unknown): WorkflowRecord {
  if (!isRecord(value)) {
    throw new Error("工作流详情响应必须是对象");
  }

  return {
    ...normalizeMetadata(value),
    definition: normalizeWorkflowDefinition(value.definition),
  };
}

async function requestEnvelope<T>(
  path: string,
  init?: RequestInit,
): Promise<ApiResponse<T>> {
  let response: Response;

  try {
    response = await fetch(`${API_BASE_URL}${path}`, {
      ...init,
      headers: {
        "Content-Type": "application/json",
        ...init?.headers,
      },
    });
  } catch (error) {
    throw new Error(
      error instanceof Error
        ? `网络请求失败：${error.message}`
        : "网络请求失败",
    );
  }

  const text = await response.text();
  let body: unknown;

  if (response.status === 204) {
    return { code: 0, message: "ok", data: undefined as T };
  }

  if (!text && response.ok) {
    return { code: 0, message: "ok", data: undefined as T };
  }

  if (text) {
    try {
      body = JSON.parse(text);
    } catch {
      throw new Error(`接口响应不是有效 JSON（HTTP ${response.status}）`);
    }
  }

  if (!response.ok) {
    const message =
      isRecord(body) && typeof body.message === "string"
        ? body.message
        : `请求失败：HTTP ${response.status}`;
    throw new WorkflowApiError(
      message,
      isRecord(body) && typeof body.code === "number" ? body.code : undefined,
      isRecord(body) ? body.data : undefined,
      isRecord(body) && typeof body.traceId === "string" ? body.traceId : undefined,
      response.status,
    );
  }

  if (!isRecord(body)) {
    throw new Error("接口响应不是统一响应结构");
  }

  const result = body as ApiResponse<unknown>;

  if (typeof result.code !== "number") {
    throw new Error("接口响应缺少业务状态码");
  }

  const data = result.data as T;

  if (result.code !== 0) {
    throw new WorkflowApiError(
      result.message || `请求失败（code=${result.code}）`,
      result.code,
      data,
      result.traceId,
      response.status,
    );
  }

  return result as ApiResponse<T>;
}

async function request<T>(path: string, init?: RequestInit): Promise<T> {
  return (await requestEnvelope<T>(path, init)).data;
}

export async function listWorkflows(): Promise<WorkflowListData> {
  const data = await request<unknown>("/workflows");

  if (!isRecord(data) || !Array.isArray(data.list)) {
    throw new Error("工作流列表接口必须返回 data.list 数组");
  }

  return {
    list: data.list.map(normalizeSummary),
    total: typeof data.total === "number" ? data.total : data.list.length,
  };
}

export async function createWorkflow(
  payload: WorkflowCreatePayload,
): Promise<WorkflowRecord> {
  const data = await request<unknown>("/workflows", {
    method: "POST",
    body: JSON.stringify(payload),
  });

  return normalizeRecord(data);
}

export async function getWorkflow(workflowId: string): Promise<WorkflowRecord> {
  const data = await request<unknown>(
    `/workflows/${encodeURIComponent(workflowId)}`,
  );

  return normalizeRecord(data);
}

export async function updateWorkflow(
  workflowId: string,
  payload: WorkflowUpdatePayload,
): Promise<WorkflowRecord> {
  const data = await request<unknown>(
    `/workflows/${encodeURIComponent(workflowId)}`,
    {
      method: "PUT",
      body: JSON.stringify(payload),
    },
  );

  return normalizeRecord(data);
}

export async function deleteWorkflow(workflowId: string): Promise<void> {
  await request<unknown>(`/workflows/${encodeURIComponent(workflowId)}`, {
    method: "DELETE",
  });
}

function waitForPoll(signal?: AbortSignal): Promise<void> {
  return new Promise((resolve, reject) => {
    if (signal?.aborted) {
      reject(new DOMException("运行轮询已取消", "AbortError"));
      return;
    }
    const cleanup = () => {
      window.clearTimeout(timer);
      signal?.removeEventListener("abort", abort);
    };
    const abort = () => {
      cleanup();
      reject(new DOMException("运行轮询已取消", "AbortError"));
    };
    const timer = window.setTimeout(() => {
      cleanup();
      resolve();
    }, 1000);
    signal?.addEventListener("abort", abort, { once: true });
  });
}

function shouldContinuePolling(data: unknown): boolean {
  if (!isRecord(data)) return false;
  const status = typeof data.status === "string" ? data.status.toLowerCase() : "";
  return status === "running" || status === "pending";
}

export async function runWorkflow(
  payload: RunWorkflowPayload,
  onSnapshot?: (snapshot: WorkflowRunResponse) => void,
  signal?: AbortSignal,
): Promise<WorkflowRunResponse> {
  const started = await requestEnvelope<unknown>("/workflows/run?async=true", {
    method: "POST",
    body: JSON.stringify(payload),
    signal,
  });
  const traceId = started.traceId;
  let data = started.data;
  onSnapshot?.({ data, traceId });

  const runId =
    isRecord(data) && (typeof data.runId === "string" || typeof data.runId === "number")
      ? String(data.runId)
      : "";

  if (!runId) {
    throw new Error("工作流异步运行接口未返回 runId");
  }

  let finalTraceId = traceId;

  // POST 的 success 只表示异步任务已受理，不能据此跳过详情查询。
  // 拿到 runId 后必须先查询一次，再由详情响应的 status 判断是否终态。
  while (true) {
    let snapshot: ApiResponse<unknown>;
    try {
      snapshot = await requestEnvelope<unknown>(
        `/workflow-runs/${encodeURIComponent(runId)}`,
        { signal },
      );
    } catch (error) {
      if (error instanceof WorkflowApiError && error.httpStatus === 404) {
        const detailError = "运行详情暂不可用（HTTP 404）";
        onSnapshot?.({ data, traceId: finalTraceId, detailError });
        return { data, traceId: finalTraceId, detailError };
      }
      throw error;
    }
    data = snapshot.data;
    finalTraceId = traceId ?? snapshot.traceId;
    onSnapshot?.({ data, traceId: finalTraceId });

    if (!shouldContinuePolling(data)) {
      break;
    }

    await waitForPoll(signal);
  }

  return { data, traceId: finalTraceId };
}

export async function getWorkflowRunDetail(
  runId: string,
): Promise<WorkflowRunResponse> {
  const response = await requestEnvelope<unknown>(
    `/workflow-runs/${encodeURIComponent(runId)}`,
  );
  return { data: response.data, traceId: response.traceId };
}
