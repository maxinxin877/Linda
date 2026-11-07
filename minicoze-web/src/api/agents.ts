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
export const getAgent = (id: string) => http.get<AgentItem>(`/agents/${id}`);
export const createAgent = (data: AgentInput) => http.post<AgentItem>('/agents', data);
export const deleteAgent = (id: string) => http.delete<void>(`/agents/${id}`);
export const updateAgent = (id: string, data: AgentInput & { revision: string }) =>
  http.put<AgentItem>(`/agents/${id}`, data);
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
}
export const getDraft = (id: string) => http.get<AgentDraft>(`/agents/${id}/draft`);
export const saveDraft = (id: string, data: Omit<AgentDraft, 'agentId' | 'draftVersionId'>) =>
  http.put<AgentDraft>(`/agents/${id}/draft`, data);
export const getBindings = (id: string, type: 'plugins' | 'knowledge-bases' | 'workflows') =>
  http.get<unknown[]>(`/agents/${id}/${type}`);
export interface PluginOption { id: string; name: string; code: string; status: string; }
export interface WorkflowOption { workflowId: string; name: string; code: string; status: string; }
export interface KnowledgeBaseOption { kbId: string; name: string; description?: string; status: string; documentCount?: number; }
export const getPlugins = () => http.get<{ list: PluginOption[] }>('/plugins', { params: { page: 1, pageSize: 100 } });
export const getWorkflows = () => http.get<{ list: WorkflowOption[] }>('/workflows');
export const getKnowledgeBases = () => http.get<{ list: KnowledgeBaseOption[] }>('/knowledge-bases', { params: { page: 1, pageSize: 100 } });
export const savePluginBindings = (id: string, items: Array<{ pluginId: string; enabled: boolean; sortOrder: number }>) => http.put<void>(`/agents/${id}/plugins`, { items });
export const saveWorkflowBindings = (id: string, items: Array<{ workflowId: string; enabled: boolean }>) => http.put<void>(`/agents/${id}/workflows`, { items });
export const saveKnowledgeBindings = (id: string, items: Array<{ knowledgeBaseId: string; enabled: boolean; topK: number; scoreThreshold: number }>) => http.put<void>(`/agents/${id}/knowledge-bases`, { items });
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
  http.post<{ agentId: string; versionId: string; versionNo: number; status: string }>(
    `/agents/${id}/publish`,
    { revision }
  );
