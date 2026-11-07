// minicoze-web/src/api/knowledge.ts
// 知识库（RAG）模块的接口封装。
// 之前这些调用散落在各页面里（KnowledgePage / KnowledgeDetailPage 直接 http.get），
// 抽出来是为了让 Agent 的知识库绑定面板能复用同一份类型与调用。
import { http } from '@/utils/request';

/** 与后端 KbVO 对齐 */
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
}) => http.post<KnowledgeBaseItem>('/knowledge-bases', body);

/** ⚠️ 后端禁止改 embeddingModelId/Dim（传了即 40000），这里只开放名称与描述 */
export const updateKnowledgeBase = (
  kbId: string,
  body: { name?: string; description?: string }
) => http.put<KnowledgeBaseItem>(`/knowledge-bases/${kbId}`, body);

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
