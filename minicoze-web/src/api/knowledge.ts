// minicoze-web/src/api/knowledge.ts
// 知识库（RAG）模块的接口封装。
// 之前这些调用散落在各页面里（KnowledgePage / KnowledgeDetailPage 直接 http.get），
// 抽出来是为了让 Agent 的知识库绑定面板能复用同一份类型与调用。
import { http, ApiError } from '@/utils/request';
import type { ChunkConfigPayload, ChunkConfigValue } from '@/components/knowledge/ChunkConfigForm';
import type { ParseConfigValue } from '@/components/knowledge/ParseConfigForm';

/** 与后端 KbVO 对齐 */
export interface KnowledgeBaseItem {
  kbId: string;
  name: string;
  description: string | null;
  embeddingModelId: string | null;
  /**
   * 建库时写入的文本快照，不跟随模型变更。
   * 展示真实生效的模型要按 embeddingModelId 查 /models/{id}。
   */
  embeddingModel: string | null;
  embeddingDim: number | null;
  status: string;
  /** 后端仅统计已 READY 的文档 —— 这是「检索就绪数」，不是库里的文档总数。真实总数看 getKnowledgeBaseStats().totalDocs */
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
  /** 库级单文档命中上限（0~50）；null = 继承全局默认（per-doc-limit，默认 2）；0 = 该库显式关闭限额 */
  maxHitsPerDocument?: number | null;
    /** 邻窗扩展半径：0 = 关闭，1 = 前后各扩展 1 条，2 = 前后各扩展 2 条 */
  expandNeighbors?: number;
  /** 是否启用 Rerank */
  rerankEnabled?: boolean;
  /** Rerank 模型 ID；null = 未配置 */
  rerankModelId?: string | null;
  /** Rerank 重排数量：1~50；null = 使用本次 topK */
  rerankTopN?: number | null;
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


/** 索引健康检查：汇总数据 */
export interface IndexHealthSummary {
  totalDocuments: number;
  healthyDocuments: number;
  processingDocuments: number;
  failedDocuments: number;
  issueDocuments: number;
  totalChunks: number;
  missingVectors: number;
  mismatchedVectors: number;
  emptyReadyDocuments: number;
  countMismatchDocuments: number;
  fullVectorRebuildDocuments: number;
}

/** 索引健康检查：问题文档 */
export interface IndexHealthIssueDocument {
  documentId: string;
  documentName: string;
  status: string;
  storedChunkCount: number;
  actualChunkCount: number;
  missingVectors: number;
  mismatchedVectors: number;
  malformedVectors: number;
  issueCodes: string[];
  suggestions: string[];
}

/** 索引健康检查：修复建议预览（只读，不执行修复） */
export interface IndexHealthRepairPreview {
  incrementalVectorDocuments: number;
  blockedVectorDocuments: number;
  fullVectorRebuildDocuments: number;
  reparseDocuments: number;
  requiresOverwriteConfirmation: boolean;
  notes: string[];
}

/** 与后端 IndexHealthVO 对齐 */
export interface IndexHealthResult {
  kbId: string;
  kbStatus: string;
  embeddingDim: number | null;
  libraryIssues: string[];
  summary: IndexHealthSummary;
  issuePage: PageResult<IndexHealthIssueDocument>;
  repairPreview: IndexHealthRepairPreview;
}

/** 索引健康检查分页参数 */
export interface IndexHealthQuery {
  page?: number;
  pageSize?: number;
}

/** 检索记录：与后端 RetrieveTraceVO 对齐 */
export interface RetrieveTraceItem {
  id: number;
  traceId: string;
  queryText: string;
  kbIds: string[];
  hitChunkIds: string[];
  topK: number;
  minScore: number | null;
  returnedCount: number;
  top1Score: number | null;
  latencyMs: number;
  createdAt: string;

  /** 本次生效的混合检索权重，null = 纯向量 */
  hybridAlpha?: number | null;
  /** 词法路候选数 */
  lexicalHits?: number;
  /** 向量路候选数 */
  vectorHits?: number;
  /** 是否执行了 Rerank */
  rerankApplied?: boolean;
  /** Rerank 耗时 */
  rerankMs?: number | null;
}

/** 检索记录分页参数 */
export interface RetrieveTraceQuery {
  page?: number;
  pageSize?: number;
  traceId?: string;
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
 * 后端单页上限 100（超出按 100 截断），需要更多请分页拉。
 *
 * @param options.silent 传 true 时失败不弹全局错误提示，由调用方自己处理
 *   （详情页用它探测「我的库是不是被停用了」，那次探测失败不该变成红 toast）
 */
export const listKnowledgeBases = (
  params?: KnowledgeQuery,
  options?: { silent?: boolean }
) =>
  http.get<PageResult<KnowledgeBaseItem>>('/knowledge-bases', {
    ...options,
    params,
  });

export const getKnowledgeBase = (kbId: string, options?: { silent?: boolean }) =>
  http.get<KnowledgeBaseItem>(`/knowledge-bases/${kbId}`, options);

/**
 * 从任意异常里取业务错误码。
 *
 * 后端有一部分业务错误走的是 **HTTP 4xx + body.code**（比如「文档不存在」是
 * HTTP 404 + code 40400）。这种响应 axios 走的是 HTTP 错误分支，抛出来的是
 * AxiosError 而不是 ApiError，直接读 error.code 读不到业务码 ——
 * 必须回落到 error.response.data.code，否则「文档没了」会被误当成「网络异常」。
 */
export function businessCode(error: unknown): number | undefined {
  if (error instanceof ApiError) return error.code;
  const resp = (error as { response?: { data?: { code?: number } } })?.response;
  const code = resp?.data?.code;
  return typeof code === 'number' ? code : undefined;
}

/**
 * 库读不到时的两种成因。
 *
 * - DISABLED：这是我的库，只是被停用了（停用后详情接口按设计返回 44001）；
 * - MISSING：库不存在 / 已删除 / 不属于当前用户。
 */
export type UnavailableKind = 'DISABLED' | 'MISSING';

/**
 * 库读不到时，区分「我的库被停了」与「不存在 / 无权访问」。
 *
 * 后端 44001 刻意不区分这四种成因（不存在 / 已软删 / 已停用 / 不属于你）——
 * 区分开等于对外暴露库的存在性，所以后端拒绝替调用方判断。
 * 前端也不能猜（猜错就会对着别人的库说「已停用，去重新启用」）。
 *
 * 判别办法：查**自己的**停用库列表。列表里只可能有自己的库，
 * 命中就是「我的库被停了」，没命中就是「不存在或无权访问」——探测本身不泄露任何信息。
 *
 * 兜底：探测失败一律按 MISSING 渲染（宁可说得含糊，也不能对别人的库乱断言）。
 */
export async function classifyUnavailableKb(
  kbId: string
): Promise<UnavailableKind> {
  try {
    const res = await listKnowledgeBases(
      { status: 'DISABLED', page: 1, pageSize: 100 },
      { silent: true }
    );
    const hit = (res?.list || []).some((k) => k.kbId === kbId);
    return hit ? 'DISABLED' : 'MISSING';
  } catch {
    return 'MISSING';
  }
}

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
  /** 库级单文档命中上限（0~50）；不传 = 继承全局默认（per-doc-limit，默认 2）；0 = 关闭限额 */
  maxHitsPerDocument?: number | null;
    /** 邻窗扩展半径：0~2；不传使用后端默认 0 */
  expandNeighbors?: number;
  /** 是否启用 Rerank；不传使用后端默认 false */
  rerankEnabled?: boolean;
  /** Rerank 模型 ID */
  rerankModelId?: string | null;
  /** Rerank TopN：1~50 */
  rerankTopN?: number | null;
}) => http.post<KnowledgeBaseItem>('/knowledge-bases', body);

/** 后端禁止改 embeddingModelId/Dim（传了即 40000），这里只开放名称、描述与图标 */
export const updateKnowledgeBase = (
  kbId: string,
  body: { name?: string; description?: string; iconType?: string; iconValue?: string }
) => http.put<KnowledgeBaseItem>(`/knowledge-bases/${kbId}`, body);

/**
 * 更新库级检索配置。
 *
 * 注意各字段的 null / 不传语义不同：
 * - topK / scoreThreshold / hybridAlpha / maxHitsPerDocument：
 *   null = 清空库级值，恢复继承全局默认。
 * - expandNeighbors：
 *   不传 = 保留原值；0 = 关闭；范围 0~2。
 * - rerankEnabled：
 *   不传 = 保留原值；false = 关闭。
 * - rerankModelId：
 *   null = 清空模型。
 * - rerankTopN：
 *   null = 使用本次 topK。
 *
 * Rerank 字段按后端约定整组更新，提交时注意同时处理相关字段。
 */
export const updateKnowledgeBaseRetrieveConfig = (
  kbId: string,
  body: {
    topK?: number | null;
    scoreThreshold?: number | null;
    hybridAlpha?: number | null;
    maxHitsPerDocument?: number | null;

    expandNeighbors?: number;

    rerankEnabled?: boolean;
    rerankModelId?: string | null;
    rerankTopN?: number | null;
  }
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
 *
 * @param options.silent 传 true 时失败不弹全局错误提示，由调用方自己处理
 */
export const setKnowledgeBaseStatus = (
  kbId: string,
  status: 'ACTIVE' | 'DISABLED',
  options?: { silent?: boolean }
) =>
  http.put<KnowledgeBaseItem>(`/knowledge-bases/${kbId}/status`, { status }, options);

/** 库级重建是同步接口；超时只代表客户端未拿到结果，不能据此重试。 */
export interface ReindexResult {
  kbId: string;
  processed: number;
  processedChunks: number;
  skipped: number;
  failed: number;
  failedDocIds: string[];
  issues: Array<{
    documentId: string | null;
    stage: 'SKIP' | 'FAIL' | 'KB';
    code: number | null;
    reason: string;
  }>;
  costMs: number;
}

export const reindexKnowledgeBase = (
  kbId: string,
  body: { force?: boolean; chunkConfig?: ChunkConfigPayload; confirmOverwrite?: boolean }
) => http.post<ReindexResult>(`/knowledge-bases/${kbId}/reindex`, body, {
  silent: true,
  timeout: 300000,
});

/**
 * 知识库统计：文档 5 态分布 + 切片/向量体量。
 *
 * 停用的库也能查（停用不等于删除）。
 */
export const getKnowledgeBaseStats = (kbId: string, options?: { silent?: boolean }) =>
  http.get<KnowledgeBaseStats>(`/knowledge-bases/${kbId}/stats`, options);


/**
 * 知识库索引健康检查。
 *
 * 只读接口：
 * - 汇总文档、切片和向量健康情况；
 * - 分页返回存在问题的文档；
 * - 返回重建建议预览，不会自动执行修复。
 *
 * 默认 page=1、pageSize=20，后端负责参数校验。
 */
export const getKnowledgeBaseIndexHealth = (
  kbId: string,
  params?: IndexHealthQuery,
  options?: { silent?: boolean }
) =>
  http.get<IndexHealthResult>(
    `/knowledge-bases/${kbId}/index-health`,
    {
      ...options,
      params,
    }
  );

/**
 * 按知识库分页查询检索记录。
 */
export const getKnowledgeBaseRetrieveTraces = (
  kbId: string,
  params?: RetrieveTraceQuery,
  options?: { silent?: boolean }
) =>
  http.get<PageResult<RetrieveTraceItem>>(
    `/knowledge-bases/${kbId}/retrieve-traces`,
    {
      ...options,
      params,
    }
  );

/**
 * 按 traceId 查询该链路下的全部检索记录。
 */
export const getRetrieveTracesByTraceId = (
  traceId: string,
  options?: { silent?: boolean }
) =>
  http.get<RetrieveTraceItem[]>(
    `/retrieve-traces/${encodeURIComponent(traceId)}`,
    options
  );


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

export const probeEmbeddingModel = (
  modelConfigId: string,
  dim?: number,
  options?: { silent?: boolean },
) =>
  http.get<ModelEmbeddingProbe>(`/embeddings/models/${modelConfigId}/probe`, {
    silent: options?.silent,
    params: dim === undefined ? undefined : { dim },
    timeout: PROBE_TIMEOUT_MS,
  });
