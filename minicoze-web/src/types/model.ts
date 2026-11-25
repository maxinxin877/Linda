// minicoze-web/src/types/model.ts
// 与后端 modelmanagement.vo 对齐的类型（基础 D）

/** 模型类型：对话 / 向量化 / 视觉理解 / 视频生成 / 重排 */
export type ModelType = 'chat' | 'embedding' | 'vision' | 'video' | 'rerank';

/** 类型 → 中文标签（表格、卡片、筛选、探活弹窗统一走这里，避免各处硬编码三元表达式） */
export const MODEL_TYPE_LABEL: Record<ModelType, string> = {
  chat: '对话',
  embedding: '向量',
  vision: '视觉理解',
  video: '视频生成',
  rerank: '重排'
};

/** 类型 → antd Tag 颜色 */
export const MODEL_TYPE_TAG_COLOR: Record<ModelType, string | undefined> = {
  chat: 'processing',
  embedding: undefined,
  vision: 'purple',
  video: 'orange',
  rerank: 'cyan'
};

/** 只有向量模型需要维度（后端 ck_model_config_embedding_dim 对另外四类要求维度为 NULL） */
export function needsEmbeddingDim(type: ModelType): boolean {
  return type === 'embedding';
}

/** 类型展示顺序：表单、筛选下拉共用，避免各处自己排 */
export const MODEL_TYPE_ORDER: ModelType[] = ['chat', 'embedding', 'vision', 'video', 'rerank'];

/**
 * 各内置服务商**实际接入过**的模型类型。
 *
 * <p>作用只是「新建模型时不让人选到该服务商根本没有的类型」——
 * DeepSeek 没有视觉/视频 API，选了只会得到一个永远调不通的配置。
 *
 * <p>是前端提示而非强约束：后端不按这张表拦截；表里没有的自定义服务商一律全类型开放
 * （无法判断，宁可放开也不误伤）。发现某家多接了一类，改这里即可。
 *
 * <p>rerank 只给确实提供 /rerank 的服务商（硅基流动、百炼）；DeepSeek / Kimi / 火山方舟
 * 目前没有对外开放的重排接口，不放进白名单，避免建出「永远调不通」的配置。
 */
export const PROVIDER_MODEL_TYPES: Record<string, ModelType[]> = {
  // 只有对话：deepseek-chat / deepseek-reasoner
  deepseek: ['chat'],
  // Moonshot 的 vision-preview 系列同样走 /chat/completions
  kimi: ['chat', 'vision'],
  // 百炼兼容模式：qwen-plus / text-embedding-v4 / qwen-vl-* / gte-rerank
  qwen: ['chat', 'embedding', 'vision', 'rerank'],
  // 硅基流动托管的开源模型：对话 / 向量 / 视觉 / bge-reranker
  siliconflow: ['chat', 'embedding', 'vision', 'rerank'],
  // 火山方舟：对话 / 向量 / 视觉 / 视频（视频走异步任务，只能登记）
  volcengine: ['chat', 'embedding', 'vision', 'video']
};

/** 该服务商可选的模型类型；未知服务商返回全部类型 */
export function allowedModelTypes(providerCode?: string | null): ModelType[] {
  if (!providerCode) {
    return MODEL_TYPE_ORDER;
  }
  return PROVIDER_MODEL_TYPES[providerCode] ?? MODEL_TYPE_ORDER;
}

/** 启用状态 */
export type ModelStatus = 'active' | 'disabled';

/** 统一分页结构（GET /models） */
export interface PageData<T> {
  total: number;
  page: number;
  pageSize: number;
  list: T[];
}

/** 服务商列表结构（GET /model-providers，不分页） */
export interface ModelProviderList {
  total: number;
  list: ModelProvider[];
}

/** 服务商（ModelProviderVO） */
export interface ModelProvider {
  id: string;
  code: string;
  name: string;
  protocol: string;
  baseUrl: string;
  icon?: string | null;
  description?: string | null;
  isBuiltin: boolean;
  status: ModelStatus;
  /** 内置服务商推荐的常用模型标识，仅前端提示 */
  suggestedModels: string[];
  createdAt: string;
}

/** 模型配置（ModelConfigVO）——注意：Key 只有脱敏前缀 */
export interface ModelConfig {
  id: string;
  providerCode: string;
  providerName?: string | null;
  name: string;
  modelName: string;
  modelType: ModelType;
  embeddingDim?: number | null;
  /** 该模型支持的向量维度档位（CSV 文本）；null/空 = 仅支持 embeddingDim 这一档 */
  embeddingDims?: string | null;
  baseUrl?: string | null;
  apiKeyPrefix: string;
  status: ModelStatus;
  remark?: string | null;
  createdAt: string;
  updatedAt: string;
}

/** 列表查询参数（GET /models） */
export interface ModelQuery {
  keyword?: string;
  providerCode?: string;
  status?: ModelStatus | '';
  modelType?: ModelType | '';
  onlyAvailable?: boolean;
  page?: number;
  pageSize?: number;
}

/** 新建模型入参（POST /models） */
export interface ModelCreateInput {
  providerCode: string;
  name: string;
  modelName: string;
  modelType: ModelType;
  embeddingDim?: number;
  /** 该模型支持的向量维度档位（CSV）；不填 = 只支持 embeddingDim */
  embeddingDims?: string;
  baseUrl?: string;
  apiKey: string;
  remark?: string;
}

/** 更新模型入参（PUT /models/{id}）——不传 apiKey 表示保持原 Key */
export interface ModelUpdateInput {
  name?: string;
  modelName?: string;
  baseUrl?: string;
  apiKey?: string;
  remark?: string;
  providerCode?: string;
  modelType?: ModelType;
  embeddingDim?: number | null;
  /** 该模型支持的向量维度档位（CSV）；可改，只影响未来新建库的可选范围 */
  embeddingDims?: string;
}

/** 启停结果（ModelStatusVO） */
export interface ModelStatusResult {
  id: string;
  status: ModelStatus;
  updatedAt: string;
}

/** 重置 Key 结果（ApiKeyResetVO）——只回前缀 */
export interface ApiKeyResetResult {
  id: string;
  apiKeyPrefix: string;
  apiKeyUpdatedAt: string;
  updatedAt: string;
}

/** 探活结果（ModelProbeResultVO）——失败也是 code=0，看 ok / reason */
export interface ModelProbeResult {
  modelConfigId: string;
  modelName: string;
  modelType: ModelType;
  ok: boolean;
  reason: string;
  message: string;
  latencyMs: number;
  httpStatus?: number | null;
  checkedAt: string;
}

/** 新建服务商入参（POST /model-providers） */
export interface ProviderCreateInput {
  code: string;
  name: string;
  protocol?: string;
  baseUrl: string;
  icon?: string;
  description?: string;
}

/** 更新服务商入参（PUT /model-providers/{id}） */
export interface ProviderUpdateInput {
  name?: string;
  baseUrl?: string;
  icon?: string;
  description?: string;
  status?: ModelStatus;
  code?: string;
  protocol?: string;
}

/** 探活失败原因 → 中文说明（与后端 ModelProbeServiceImpl 的常量一一对应） */
export const PROBE_REASON_LABEL: Record<string, string> = {
  OK: '连接正常',
  UNAUTHORIZED: 'API Key 无效或已过期',
  MODEL_NOT_FOUND: '上游不认识该模型标识',
  RATE_LIMITED: '上游限流',
  TIMEOUT: '连接上游超时',
  UNREACHABLE: '无法连接上游地址',
  BAD_RESPONSE: '上游响应不符合预期',
  UPSTREAM_ERROR: '上游返回异常',
  KEY_UNREADABLE: 'API Key 无法解密，请重置',
  MODEL_DISABLED: '连接正常，但模型已停用',
  PROVIDER_DISABLED: '连接正常，但所属服务商已停用',
  /** 该类型没有同步探活端点（目前只有视频生成）：结论是"不支持"，不是"连不上" */
  UNSUPPORTED: '该类型暂不支持一键探活'
};
