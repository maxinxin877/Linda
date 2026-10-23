
const API_BASE_URL =
  import.meta.env.VITE_API_BASE_URL ??
  'https://6e4a6374.r32.cpolar.top/api';

// 后端统一响应结构
export interface ApiResponse<T> {
  code: number;
  message: string;
  data: T;
  traceId?: string;
}

// 工作流数据结构
export interface WorkflowPayload {
  name: string;
  code: string;
  description: string;
  definition: {
    nodes: unknown[];
    edges: unknown[];
  };
}

// 后端返回的工作流数据
export interface WorkflowRecord extends WorkflowPayload {
  workflowId: string;
  status?: string;
  createdAt?: string;
  updatedAt?: string;
}

// 保存工作流到
export async function saveWorkflow(
  workflow: WorkflowPayload
): Promise<WorkflowRecord> {
  const response = await fetch(`${API_BASE_URL}/workflows`, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
    },
    body: JSON.stringify(workflow),
  });

  if (!response.ok) {
    throw new Error(`保存失败：HTTP ${response.status}`);
  }

  const result: ApiResponse<WorkflowRecord> = await response.json();

  if (result.code !== 0) {
    throw new Error(result.message || '保存工作流失败');
  }

  return result.data;
}

// 根据工作流 ID 加载工作流
export async function getWorkflow(
  workflowId: string
): Promise<WorkflowRecord> {
  const response = await fetch(
    `${API_BASE_URL}/workflows/${encodeURIComponent(workflowId)}`
  );

  if (!response.ok) {
    throw new Error(`加载失败：HTTP ${response.status}`);
  }

  const result: ApiResponse<WorkflowRecord> = await response.json();

  if (result.code !== 0) {
    throw new Error(result.message || '加载工作流失败');
  }

  return result.data;
}


export interface RunWorkflowPayload {
  workflowId: string
  toolCallId: string
  inputParams: Record<string, unknown>
}

export async function runWorkflow(
  payload: RunWorkflowPayload,
): Promise<unknown> {
  const response = await fetch(`${API_BASE_URL}/workflows/run`, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
    },
    body: JSON.stringify(payload),
  })

  const result = await response.json()

  if (!response.ok) {
    throw new Error(
      result.message || `运行失败：HTTP ${response.status}`,
    )
  }

  if (result.code !== undefined && result.code !== 0) {
    throw new Error(result.message || '工作流运行失败')
  }

  return result.data ?? result
}


/** 更新已有工作流 */
export async function updateWorkflow(
  workflowId: string,
  workflow: WorkflowPayload,
): Promise<WorkflowRecord> {
  const response = await fetch(
    `${API_BASE_URL}/workflows/${encodeURIComponent(workflowId)}`,
    {
      method: 'PUT',
      headers: {
        'Content-Type': 'application/json',
      },
      body: JSON.stringify(workflow),
    },
  )

  if (!response.ok) {
    throw new Error(`更新失败：HTTP ${response.status}`)
  }

  const result: ApiResponse<WorkflowRecord> = await response.json()

  if (result.code !== 0) {
    throw new Error(result.message || '更新工作流失败')
  }

  return result.data
}

