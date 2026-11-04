// minicoze-web/src/api/model.ts
// 基础 D 模型管理的全部接口封装（管理面 13 个端点里前端用到的 12 个）
import { http } from '@/utils/request';
import type {
  ApiKeyResetResult,
  ModelConfig,
  ModelCreateInput,
  ModelProbeResult,
  ModelProvider,
  ModelProviderList,
  ModelQuery,
  ModelStatus,
  ModelStatusResult,
  ModelUpdateInput,
  PageData,
  ProviderCreateInput,
  ProviderUpdateInput
} from '@/types/model';

export const modelApi = {
  // ---------- 服务商 ----------
  listProviders: (params?: { status?: string; includeDisabled?: boolean; keyword?: string }) =>
    http.get<ModelProviderList>('/model-providers', { params }),

  createProvider: (body: ProviderCreateInput) =>
    http.post<ModelProvider>('/model-providers', body),

  updateProvider: (id: string, body: ProviderUpdateInput) =>
    http.put<ModelProvider>(`/model-providers/${id}`, body),

  deleteProvider: (id: string) => http.delete<void>(`/model-providers/${id}`),

  // ---------- 模型配置 ----------
  listModels: (params: ModelQuery) => http.get<PageData<ModelConfig>>('/models', { params }),

  createModel: (body: ModelCreateInput) => http.post<ModelConfig>('/models', body),

  updateModel: (id: string, body: ModelUpdateInput) =>
    http.put<ModelConfig>(`/models/${id}`, body),

  deleteModel: (id: string) => http.delete<void>(`/models/${id}`),

  updateModelStatus: (id: string, status: ModelStatus) =>
    http.put<ModelStatusResult>(`/models/${id}/status`, { status }),

  resetApiKey: (id: string, apiKey: string) =>
    http.put<ApiKeyResetResult>(`/models/${id}/api-key`, { apiKey }),

  /** 连通性探活：失败也是 code=0，结论在 data.ok / data.reason */
  probeModel: (id: string) => http.post<ModelProbeResult>(`/models/${id}/test`)
};
