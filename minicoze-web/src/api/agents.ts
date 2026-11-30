import { http } from '../utils/request';

export interface AgentItem {
  id: string;
  name: string;
  description?: string | null;
  avatarUrl?: string | null;
  status: 'DRAFT' | 'PUBLISHED' | 'ARCHIVED';
  revision: string;
  currentDraftId?: string | null;
  publishedVersionId?: string | null;
  hasUnpublishedChanges?: boolean;
  createdAt?: string;
  updatedAt?: string;
}

export interface AgentPage {
  items: AgentItem[];
  total: number;
  page: number;
  pageSize: number;
}

export interface AgentInput {
  name: string;
  description?: string;
  avatarUrl?: string | null;
}

export const getAgents = (params?: Record<string, string | number>) =>
  http.get<AgentPage>('/agents', { params });

/**
 * 已发布的智能体列表。
 *
 * API Key 绑定智能体时只能选已发布的 —— 没发布的没有可运行的版本，
 * 绑了等于给一把调不通的 Key。
 */
export const getPublishedAgents = (pageSize = 100): Promise<AgentPage> =>
  http.get<AgentPage>('/agents', { params: { status: 'PUBLISHED', page: 1, pageSize } });
export const getAgent = (id: string) => http.get<AgentItem>(`/agents/${id}`);
export const createAgent = (data: AgentInput) => http.post<AgentItem>('/agents', data);
export const deleteAgent = (id: string) => http.delete<void>(`/agents/${id}`);
export const updateAgent = (id: string, data: AgentInput & { revision: string }) =>
  http.put<AgentItem>(`/agents/${id}`, data);
export const saveAgentConfiguration = (id: string, data: AgentInput & Omit<AgentDraft, 'agentId' | 'draftVersionId'>) =>
  http.put<{ agent: AgentItem; draft: AgentDraft }>(`/agents/${id}/configuration`, data);
export interface AgentDraft {
  agentId: string;
  draftVersionId: string;
  revision: string;
  systemPrompt?: string;
  welcomeMessage?: string;
  modelConfigId?: string | null;
  temperature?: number;
  topP?: number;
  maxTokens?: number;
  historyTurns?: number;
  /**
   * 工具调用轮数上限（1~10）。null 表示走后端默认 3 轮。
   *
   * 这个字段和 visionConfigId 曾被 merge-preview 的一次合并整条删掉，
   * 表现为「配置页能设、实际不生效」。恢复时保留注释，避免再被删一次。
   */
  toolCallLimit?: number | null;
  /** 视觉模型配置 id（model_config.id）；null 表示该 Agent 不支持读图 */
  visionConfigId?: string | null;
}
export const getDraft = (id: string) => http.get<AgentDraft>(`/agents/${id}/draft`);
export const saveDraft = (id: string, data: Omit<AgentDraft, 'agentId' | 'draftVersionId'>) =>
  http.put<AgentDraft>(`/agents/${id}/draft`, data);
export const getBindings = (id: string, type: 'plugins' | 'knowledge-bases' | 'workflows') =>
  http.get<unknown[]>(`/agents/${id}/${type}`);
// ---------- 资源选项（插件 / 工作流 / 知识库）----------

export interface PluginOption { id: string; name: string; code: string; status: string; }
export interface WorkflowOption { workflowId: string; name: string; code: string; status: string; }
export interface KnowledgeBaseOption { kbId: string; name: string; description?: string; status: string; documentCount?: number; }

export const getPlugins = () => http.get<{ list: PluginOption[] }>('/plugins', { params: { page: 1, pageSize: 100 } });
export const getWorkflows = () => http.get<{ list: WorkflowOption[] }>('/workflows');
export const getKnowledgeBases = () => http.get<{ list: KnowledgeBaseOption[] }>('/knowledge-bases', { params: { page: 1, pageSize: 100 } });

export interface AgentRevisionResponse {
  revision: string;
  changed: boolean;
  hasUnpublishedChanges: boolean;
}
export const savePluginBindings = (id: string, items: Array<{ pluginId: string; enabled: boolean; sortOrder: number; configJson?: Record<string, unknown> | null }>) => http.put<AgentRevisionResponse>(`/agents/${id}/plugins`, { items });
export const saveWorkflowBindings = (id: string, items: Array<{ workflowId: string; enabled: boolean; configJson?: Record<string, unknown> | null }>) => http.put<AgentRevisionResponse>(`/agents/${id}/workflows`, { items });

// ---------- 知识库绑定（带召回调参）----------

/** 后端 ResourceBindingVO */
export interface ResourceBinding {
  bindId: string;
  agentId: string;
  /** 绑定的资源 ID（知识库场景就是 kbId） */
  resourceId: string;
  enabled: boolean;
  /** 召回条数 */
  topK?: number | null;
  /** 相似度阈值 0~1 */
  scoreThreshold?: number | null;
  configJson?: Record<string, unknown> | null;
  createdAt?: string;
}

/** PUT /agents/{id}/knowledge-bases 的单项。⚠️ 这是「全量覆盖」语义，不是增量 */
export interface KnowledgeBindingItem {
  knowledgeBaseId: string;
  enabled?: boolean;
  /** 召回条数，>= 1 */
  topK?: number;
  /** 相似度阈值，0~1 */
  scoreThreshold?: number;
}

export const getKnowledgeBindings = (id: string) =>
  http.get<ResourceBinding[]>(`/agents/${id}/knowledge-bases`);

/** 全量保存：传空数组即清空全部绑定 */
export const saveKnowledgeBindings = (id: string, items: KnowledgeBindingItem[]) =>
  http.put<AgentRevisionResponse>(`/agents/${id}/knowledge-bases`, { items });

export const deleteKnowledgeBinding = (id: string, kbId: string) =>
  http.delete<void>(`/agents/${id}/knowledge-bases/${kbId}`);
export interface ModelConfig {
  id: string;
  providerCode: string;
  providerName?: string;
  name: string;
  modelName: string;
  modelType?: 'chat' | 'embedding' | string;
  status: string;
}
export interface ModelConfigPage {
  items?: ModelConfig[];
  list?: ModelConfig[];
  total: number;
}
export const getModelConfigs = () =>
  http.get<ModelConfigPage>('/models', { params: { page: 1, pageSize: 100, onlyAvailable: true } });
export const publishAgent = (id: string, revision: string) =>
  http.post<{ agentId: string; versionId: string; versionNo: number; status: string; revision: string }>(
    `/agents/${id}/publish`,
    { revision }
  );
