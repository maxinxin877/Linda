// minicoze-web/src/api/knowledge.ts
// 知识库（RAG）模块的接口封装。
// 之前这些调用散落在各页面里（KnowledgePage / KnowledgeDetailPage 直接 http.get），
// 抽出来是为了让 Agent 的知识库绑定面板能复用同一份类型与调用。
import { http } from '@/utils/request';
import type { ChunkConfigValue } from '@/components/knowledge/ChunkConfigForm';
import type { ParseConfigValue } from '@/components/knowledge/ParseConfigForm';

/** 与后端 KbVO 对齐 */
export interface ReindexKbDTO {
  /** 仅控制向量是否全量删除重建 */
  force?: boolean;
  /** 仅控制是否按新策略重切；null 表示沿用文档快照 */
  chunkConfig?: import('@/components/knowledge/ChunkConfigForm').ChunkConfigPayload | null;
  /** 重切路径下是否确认覆盖 READY 文档的手工切片 */
  confirmOverwrite?: boolean;
}

export interface ReindexIssue {
  documentId: string | null;
  stage: 'SKIP' | 'FAIL' | 'KB' | string;
  code: number | null;
  reason: string;
}

export interface ReindexResultVO {
  kbId: string;
  processed: number;
  processedChunks: number;
  skipped: number;
  failed: number;
  failedDocIds: string[];
  issues: ReindexIssue[];
  costMs: number;
}

/** 与检索接口 HitVO 对齐 */
export interface HitScoreFields {
  score: number;
  fusedScore?: number | null;
  lexicalScore?: number | null;
  rrfScore?: number | null;
}

/** 知识库级重建索引（后端同步处理，最长等待 5 分钟） */
export const reindexKb = (kbId: string, body: ReindexKbDTO) =>
  http.post<ReindexResultVO>(`/knowledge-bases/${kbId}/reindex`, body, {
    timeout: 300000,
  });

export interface KnowledgeBaseItem {
  kbId: string;
  name: string;
  description: string | null;
  embeddingModelId: string | null;
  /**
   * ⚠️ 建库时写入的文本快照，不跟随模型变更。
   * 展示真实生效的模型要按 embeddingModelId 查 /models/{id}。
   */
  embeddingModel: string | null;
  embeddingDim: number | null;
  status: string;
  /** ⚠️ 后端仅统计已 READY 的文档 —— 这是「检索就绪数」，不是库里的文档总数。真实总数看 getKnowledgeBaseStats().totalDocs */
  documentCount: number;
  /** 库级默认召回条数；null = 继承全局默认 */
  defaultTopK?: number | null;
  /** 库级默认最小相似度；null = 继承全局默认 */
  defaultScoreThreshold?: number | null;
  /** 图标类型：emoji / image */
  iconType?: string | null;
  /** 图标值：emoji 字符或图片 URL */
  iconValue?: string | null;
  /** 当前生效的召回条数（库级优先，否则全局默认） */
  effectiveTopK?: number | null;
  /** 当前生效的最小相似度（库级优先，否则全局默认） */
  effectiveMinScore?: number | null;
  /** 库级默认切片配置；null = 不设默认，新登记文档走全局默认档 */
  chunkConfig?: ChunkConfigValue | null;
  /** 库级解析配置；null = 全关（与上线前一致） */
  parseConfig?: ParseConfigValue | null;
  /** 混合检索权重 0~1；null = 继承全局默认 0（纯向量） */
  hybridAlpha?: number | null;
  /** 当前生效的混合检索权重（库级优先，否则全局默认 0） */
  effectiveHybridAlpha?: number | null;
  createdAt: string;
  /** 最后更新时间：改名/改描述/状态变更/文档增删都会刷新 */
  updatedAt?: string | null;
}

/** 与后端 KbStatsVO 对齐 */
export interface KnowledgeBaseStats {
  /** 全部未软删文档数（口径不同于 documentCount） */
  totalDocs: number;
  readyDocs: number;
  failedDocs: number;
  /** UPLOADED/PARSING/CHUNKING/EMBEDDING 合计 */
  processingDocs: number;
  totalChunks: number;
  enabledChunks: number;
  totalChunkChars: number;
  totalVectors: number;
  totalParsedChars: number;
}

/** 与后端 PageVO 对齐 */
export interface PageResult<T> {
  total: number;
  page: number;
  pageSize: number;
  list: T[];
}

/** 列表排序字段（后端 SORT_FIELDS） */
export type KnowledgeSort = 'created_at' | 'updated_at' | 'name';

/** 列表状态过滤（后端 KB_STATUSES） */
export type KnowledgeStatusFilter = 'ACTIVE' | 'DISABLED';

export interface KnowledgeQuery {
  page?: number;
  pageSize?: number;
  keyword?: string;
  /** 状态过滤，省略 = 全部 */
  status?: KnowledgeStatusFilter;
  /** 排序，省略 = created_at */
  sort?: KnowledgeSort;
}

/**
 * 知识库分页列表。
 * ⚠️ 后端单页上限 100（超出按 100 截断），需要更多请分页拉。
 */
export const listKnowledgeBases = (params?: KnowledgeQuery) =>
  http.get<PageResult<KnowledgeBaseItem>>('/knowledge-bases', { params });

export const getKnowledgeBase = (kbId: string) =>
  http.get<KnowledgeBaseItem>(`/knowledge-bases/${kbId}`);

export const createKnowledgeBase = (body: {
  name: string;
  description?: string;
  embeddingModelId: string;
  /** 向量维度；不传 = 用模型配置的默认维度。必须在该模型支持的档位内 */
  embeddingDim?: number;
  /** 库级默认召回条数；不传 = 继承全局默认 */
  defaultTopK?: number | null;
  /** 库级默认最小相似度；不传 = 继承全局默认 */
  defaultScoreThreshold?: number | null;
  /** 图标类型：emoji / image */
  iconType?: string;
  /** 图标值：emoji 字符或图片 URL */
  iconValue?: string;
  /** 库级默认切片配置；不传 = 用全局默认档 */
  chunkConfig?: ChunkConfigValue | null;
  /** 库级解析配置；不传 = 全关 */
  parseConfig?: ParseConfigValue | null;
  /** 混合检索权重 0~1；不传 = 继承全局默认 0（纯向量） */
  hybridAlpha?: number | null;
}) => http.post<KnowledgeBaseItem>('/knowledge-bases', body);

/** ⚠️ 后端禁止改 embeddingModelId/Dim（传了即 40000），这里只开放名称、描述与图标 */
export const updateKnowledgeBase = (
  kbId: string,
  body: { name?: string; description?: string; iconType?: string; iconValue?: string }
) => http.put<KnowledgeBaseItem>(`/knowledge-bases/${kbId}`, body);

/**
 * 更新库级检索配置（topK / 阈值 / 混合检索权重 α）。
 *
 * ⚠️ 独立端点：这里字段传 null 的语义是「清空库级值、恢复继承全局默认」，
 * 与 updateKnowledgeBase 里「null = 不改」不同。
 */
export const updateKnowledgeBaseRetrieveConfig = (
  kbId: string,
  body: { topK?: number | null; scoreThreshold?: number | null; hybridAlpha?: number | null }
) => http.put<KnowledgeBaseItem>(`/knowledge-bases/${kbId}/retrieve-config`, body);

/**
 * 更新库级解析配置（五个开关）。
 *
 * ⚠️ 独立端点：传空对象 = 清空库级值，恢复「全关」。
 */
export const updateKnowledgeBaseParseConfig = (
  kbId: string,
  body: ParseConfigValue | Record<string, never>
) => http.put<KnowledgeBaseItem>(`/knowledge-bases/${kbId}/parse-config`, body);

export const deleteKnowledgeBase = (kbId: string) =>
  http.delete<void>(`/knowledge-bases/${kbId}`);

/**
 * 启用 / 停用知识库。
 *
 * 停用只改 status，库内文档/切片/向量保留；运行时检索要求 kb.status=ACTIVE，
 * 停用后该库不再被召回，重新启用即恢复。
 *
 * ⚠️ 停用后 GET /knowledge-bases/{id} 返回 44001（库“不可读”），
 * 但列表页仍能看到它，stats 端点也仍可查。
 */
export const setKnowledgeBaseStatus = (
  kbId: string,
  status: 'ACTIVE' | 'DISABLED'
) => http.put<KnowledgeBaseItem>(`/knowledge-bases/${kbId}/status`, { status });

/**
 * 知识库统计：文档 5 态分布 + 切片/向量体量。
 *
 * 停用的库也能查（停用不等于删除）。
 */
export const getKnowledgeBaseStats = (kbId: string) =>
  http.get<KnowledgeBaseStats>(`/knowledge-bases/${kbId}/stats`);

/** 与后端 EmbeddingProbeVO 对齐 */
export interface EmbeddingProbe {
  /** 模型列表接口是否可达 */
  listReachable: boolean;
  /** 委托 Embedding 接口是否可达（后端会真调一次向量化） */
  embedReachable: boolean;
  /** 可用 embedding 配置数量 */
  availableEmbeddingCount: number;
  /** 整体是否可用 = listReachable && embedReachable && count > 0 */
  reachable: boolean;
}

/**
 * Embedding 探活（建库页前置提示）。
 *
 * ⚠️ 探活失败也是 code=0，结论在 data.reachable 里 —— 不能当异常处理。
 * 后端会真的发一次向量化请求（打到真实服务商），所以结果可信。
 */
export const probeEmbedding = () =>
  http.get<EmbeddingProbe>('/embeddings/models');

/** 与后端 ModelEmbeddingProbeVO 对齐 */
export interface ModelEmbeddingProbe {
  /** 模型配置 ID */
  modelConfigId: string;
  /** 模型名称 */
  modelName?: string | null;
  /** 探活使用的向量维度 */
  dim?: number | null;
  /** 该模型是否可达（后端真的发了一次 embed 请求） */
  reachable: boolean;
  /** 失败原因；可达时为 null */
  reason?: string | null;
}

/**
 * 单个 Embedding 模型探活。
 *
 * ⚠️ 探活失败也是 code=0，结论在 data.reachable 里。
 * 后端会按指定维度真的发一次 embed 请求（打到真实服务商），结果可信。
 *
 * ⚠️ 必须显式放宽超时：默认 axios 超时 10s，而探活是一次真实的上游调用，
 * 实测偶发 40s+（上游抽风时）。用默认 10s 会把「慢但成功」误报成
 * ECONNABORTED，用户看到的是「探活失败」而其实只是慢。
 * 后端已保证只打一次、不重试，单次最坏 = 连接 3s + 读 30s，故取 40s。
 */
export const PROBE_TIMEOUT_MS = 40000;

export const probeEmbeddingModel = (modelConfigId: string, dim?: number) =>
  http.get<ModelEmbeddingProbe>(`/embeddings/models/${modelConfigId}/probe`, {
    params: dim === undefined ? undefined : { dim },
    timeout: PROBE_TIMEOUT_MS,
  });


