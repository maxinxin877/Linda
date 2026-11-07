import type {
  ApiResponse,
  RunWorkflowPayload,
  WorkflowCreatePayload,
  WorkflowListData,
  WorkflowMetadata,
  WorkflowRecord,
  WorkflowSummary,
  WorkflowUpdatePayload,
} from "../types/workflow";
import { normalizeWorkflowDefinition } from "../utils/workflowSerializer";

const API_BASE_URL = (import.meta.env.VITE_API_BASE_URL ?? "/api").replace(
  /\/+$/,
  "",
);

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

async function request<T>(path: string, init?: RequestInit): Promise<T> {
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
    return undefined as T;
  }

  if (!text && response.ok) {
    return undefined as T;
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
    throw new Error(message);
  }

  if (!isRecord(body)) {
    throw new Error("接口响应不是统一响应结构");
  }

  const result = body as ApiResponse<unknown>;

  if (typeof result.code !== "number") {
    throw new Error("接口响应缺少业务状态码");
  }

  if (result.code !== 0) {
    throw new Error(result.message || `请求失败（code=${result.code}）`);
  }

  return result.data as T;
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

export async function runWorkflow(
  payload: RunWorkflowPayload,
): Promise<unknown> {
  return request<unknown>("/workflows/run", {
    method: "POST",
    body: JSON.stringify(payload),
  });
}
