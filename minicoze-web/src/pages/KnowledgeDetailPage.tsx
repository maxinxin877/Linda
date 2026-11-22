// import { useState, useEffect, useCallback, useMemo } from 'react';
// import {
//   Typography, Button, Table, Tag, Space, Select, Progress, Tooltip,
//   theme, Modal, Row, Col, Input, Checkbox,
// } from 'antd';
// import {
//   ArrowLeftOutlined,
//   ExperimentOutlined,
//   ReloadOutlined,
//   SearchOutlined,
//   SettingOutlined,
//   FileTextOutlined,
//   CheckCircleOutlined,
//   DatabaseOutlined,
// } from '@ant-design/icons';
// import { useParams, useNavigate, Link } from 'react-router-dom';
// import type { ColumnsType } from 'antd/es/table';
// import { http, ApiError } from '@/utils/request';
// import { message } from '@/utils/message';
// import {
//   getDocumentImpact,
//   batchDeleteDocuments,
//   batchReparseDocuments,
//   type DocumentImpact,
// } from '@/api/document';
// import FileUploader from '@/components/FileUploader';
// import ChunkConfigForm, {
//   CHUNK_CONFIG_DEFAULTS,
//   chunkConfigForRequest,
//   type ChunkConfigValue,
// } from '@/components/knowledge/ChunkConfigForm';
// import ParseConfigForm, {
//   PARSE_CONFIG_DEFAULTS,
//   type ParseConfigValue,
// } from '@/components/knowledge/ParseConfigForm';
// import RetrievalConfigPanel, {
//   type RetrievalConfigValue,
// } from '@/components/knowledge/RetrievalConfigPanel';
// import EmptyState from '@/components/status/EmptyState';
// import LoadingState from '@/components/status/LoadingState';
// import ErrorState from '@/components/status/ErrorState';
// import KbIconView from '@/components/KbIconView';
// import { ConfirmDelete } from '@/utils/confirm';

// const { Title, Text } = Typography;

// interface KbInfo {
//   kbId: string;
//   name: string;
//   description: string | null;
//   embeddingModelId: string | null;
//   embeddingModel: string | null;
//   embeddingDim: number | null;
//   status: string;
//   documentCount: number;
//   defaultTopK?: number | null;
//   defaultScoreThreshold?: number | null;
//   /** 库级默认切片配置；null = 未设置，新登记文档走全局默认档 */
//   chunkConfig?: ChunkConfigValue | null;
//   /** 库级解析配置；null = 全关（与上线前一致） */
//   parseConfig?: ParseConfigValue | null;
//   /** 混合检索权重；null = 继承全局默认 0（纯向量） */
//   hybridAlpha?: number | null;
//   /** 当前生效的混合检索权重 */
//   effectiveHybridAlpha?: number | null;
//   iconType?: string | null;
//   iconValue?: string | null;
//   effectiveTopK?: number | null;
//   effectiveMinScore?: number | null;
//   createdAt: string;
//   updatedAt?: string | null;
// }

// interface KbStats {
//   totalDocs: number;
//   readyDocs: number;
//   failedDocs: number;
//   processingDocs: number;
//   totalChunks: number;
//   enabledChunks: number;
//   totalChunkChars: number;
//   totalVectors: number;
//   totalParsedChars: number;
// }

// interface EmbeddingModelInfo {
//   id: string;
//   name: string;
//   modelName: string;
//   embeddingDim?: number | null;
//   status: string;
// }

// interface DocItem {
//   docId: string;
//   kbId: string;
//   originalName: string;
//   fileType: string;
//   fileSize: number;
//   status: 'UPLOADED' | 'PARSING' | 'CHUNKING' | 'EMBEDDING' | 'READY' | 'FAILED';
//   indexStatus?: string;
//   failedReason?: string | null;
//   errorStage?: string | null;
//   pageCount?: number | null;
//   parsedChars?: number | null;
//   totalChunks: number;
//   totalChars?: number | null;
//   /** 切片配置快照：这份文档当时是按什么切的 */
//   chunkConfig?: ChunkConfigValue | null;
//   createdAt: string;
//   updatedAt?: string | null;
// }

// interface IndexStatus {
//   docId: string;
//   status: string;
//   failedReason?: string | null;
//   errorStage?: string | null;
//   progress?: { stage: string; totalChunks: number; embeddedChunks: number };
// }

// const STATUS_FILTERS = [
//   { value: 'ALL', label: '全部状态' },
//   { value: 'READY', label: '已就绪' },
//   { value: 'PROCESSING', label: '处理中' },
//   { value: 'FAILED', label: '失败' },
// ];

// const DOC_STATUS: Record<string, { label: string; color?: string }> = {
//   UPLOADED: { label: '待解析', color: 'default' },
//   PARSING: { label: '解析中', color: 'processing' },
//   CHUNKING: { label: '切片中', color: 'processing' },
//   EMBEDDING: { label: '向量化中', color: 'processing' },
//   READY: { label: '已就绪', color: 'success' },
//   FAILED: { label: '失败', color: 'error' },
// };

// const STRATEGY_LABEL: Record<string, string> = {
//   default: '默认（按字符）',
//   markdown: '结构感知',
//   custom: '自定义',
// };

// /** 解析配置里已开启的项数（详情页概览用） */
// function parseConfigEnabledCount(config?: ParseConfigValue | null): number {
//   if (!config) return 0;
//   return Object.values(config).filter(Boolean).length;
// }

// const PROCESSING_STATES = ['UPLOADED', 'PARSING', 'CHUNKING', 'EMBEDDING'];

// /**
//  * 可以重建索引的文档状态。
//  *
//  * - FAILED：本来就没有可用切片，重建不丢东西，直接做；
//  * - READY：切片可能被人手工编辑过，重建会覆盖 → 前端弹二次确认，
//  *   并带 confirmOverwrite=true（后端不确认就拒）。
//  *
//  * 四个中间态不行：Job 在途，手工插入会撞唯一索引。
//  */
// const REPARSEABLE_STATES = ['FAILED', 'READY'];

// /** 文档列表默认每页条数（服务端分页，上限 100） */
// const DEFAULT_DOC_PAGE_SIZE = 10;

// /** 搜索词防抖：每敲一个字都打一次后端会把库拖垮 */
// const KEYWORD_DEBOUNCE_MS = 350;

// function formatSize(bytes: number) {
//   if (!bytes) return '0 B';
//   const k = 1024;
//   const sizes = ['B', 'KB', 'MB', 'GB'];
//   const i = Math.floor(Math.log(bytes) / Math.log(k));
//   return `${parseFloat((bytes / Math.pow(k, i)).toFixed(2))} ${sizes[i]}`;
// }

// function formatDate(iso?: string | null) {
//   if (!iso) return '-';
//   return iso.replace('T', ' ').slice(0, 16);
// }

// function KnowledgeDetailPage() {
//   const { id } = useParams();
//   const navigate = useNavigate();
//   const { token } = theme.useToken();

//   const [data, setData] = useState<DocItem[]>([]);
//   const [total, setTotal] = useState(0);
//   const [loading, setLoading] = useState(true);
//   const [loadFailed, setLoadFailed] = useState(false);
//   const [kbUnavailable, setKbUnavailable] = useState(false);
//   const [kbInfo, setKbInfo] = useState<KbInfo | null>(null);
//   const [kbStats, setKbStats] = useState<KbStats | null>(null);
//   const [modelInfo, setModelInfo] = useState<EmbeddingModelInfo | null>(null);
//   const [statusFilter, setStatusFilter] = useState('ALL');
//   const [keyword, setKeyword] = useState('');
//   /** 真正发给后端的关键词（防抖后的值） */
//   const [keywordQuery, setKeywordQuery] = useState('');
//   /** 文档列表服务端分页：页码与页大小都受控，不再一次拉全量再本地分页 */
//   const [docPage, setDocPage] = useState(1);
//   const [docPageSize, setDocPageSize] = useState(DEFAULT_DOC_PAGE_SIZE);
//   const [retrieveConfigOpen, setRetrieveConfigOpen] = useState(false);
//   /**
//    * 库级检索参数草稿：null = 继承全局默认。
//    *
//    * ⚠️ 用**库级值**（defaultTopK）填草稿，不能用生效值（effectiveTopK）——
//    * 生效值是「库级 ?? 全局」算出来的，拿它回填再保存，就把「继承」
//    * 默默变成了「写死一个具体值」，以后改全局默认它不跟了。
//    */
//   const [retrieveDraft, setRetrieveDraft] = useState<RetrievalConfigValue>({
//     topK: null,
//     scoreThreshold: null,
//     hybridAlpha: null,
//   });
//   const [retrieveSaving, setRetrieveSaving] = useState(false);

//   /** 库级解析配置的编辑弹窗 */
//   const [parseConfigOpen, setParseConfigOpen] = useState(false);
//   const [parseConfigDraft, setParseConfigDraft] = useState<ParseConfigValue>(PARSE_CONFIG_DEFAULTS);
//   const [parseConfigSaving, setParseConfigSaving] = useState(false);
//   /** 库级默认切片配置的编辑弹窗 */
//   const [chunkConfigOpen, setChunkConfigOpen] = useState(false);
//   const [chunkConfigDraft, setChunkConfigDraft] = useState<ChunkConfigValue>(CHUNK_CONFIG_DEFAULTS);
//   const [chunkConfigSaving, setChunkConfigSaving] = useState(false);
//   const [progressMap, setProgressMap] = useState<Record<string, IndexStatus>>({});
//   const [expandedRowKeys, setExpandedRowKeys] = useState<React.Key[]>([]);
//   const [selectedDocIds, setSelectedDocIds] = useState<React.Key[]>([]);

//   const fetchData = useCallback(async () => {
//     if (!id) return;
//     try {
//       setLoading(true);
//       setLoadFailed(false);
//       const [infoRes, docRes] = await Promise.all([
//         http.get<KbInfo>(`/knowledge-bases/${id}`),
//         http.get<{ list: DocItem[]; total: number }>(
//           `/knowledge-bases/${id}/documents`,
//           {
//             // 真分页：页码、页大小、状态筛选、关键词全部下推服务端。
//             // 原来「一次拉 100 条再本地过滤+分页」有两个错：
//             //   1. 超过 100 篇的库，第 101 篇起根本看不到；
//             //   2. 状态/关键词筛选在前端做，只过滤当前页，
//             //      筛选结果的条数与页码都是假的。
//             params: {
//               page: docPage,
//               pageSize: docPageSize,
//               status: statusFilter === 'ALL' ? undefined : statusFilter,
//               keyword: keywordQuery || undefined,
//             },
//           }
//         ),
//       ]);

//       setKbInfo(infoRes);
//       setData(docRes?.list || []);
//       setTotal(docRes?.total || 0);

//       try {
//         const statsRes = await http.get<KbStats>(`/knowledge-bases/${id}/stats`);
//         setKbStats(statsRes);
//       } catch (e) {
//         console.error('查询知识库统计失败', e);
//         setKbStats(null);
//       }

//       if (infoRes?.embeddingModelId) {
//         try {
//           const m = await http.get<EmbeddingModelInfo>(
//             `/models/${infoRes.embeddingModelId}`
//           );
//           setModelInfo(m);
//         } catch (e) {
//           console.error('查询向量模型配置失败', e);
//           setModelInfo(null);
//         }
//       } else {
//         setModelInfo(null);
//       }
//     } catch (error) {
//       if (error instanceof ApiError && error.code === 44001) {
//         console.warn('知识库不可读（已停用或已删除）', error.message);
//         setKbUnavailable(true);
//       } else {
//         console.error('获取知识库详情失败', error);
//         setLoadFailed(true);
//       }
//     } finally {
//       setLoading(false);
//     }
//   }, [id, docPage, docPageSize, statusFilter, keywordQuery]);

//   useEffect(() => {
//     void fetchData();
//   }, [fetchData]);

//   // 搜索词防抖：停手 350ms 才发请求
//   useEffect(() => {
//     const timer = window.setTimeout(() => setKeywordQuery(keyword.trim()), KEYWORD_DEBOUNCE_MS);
//     return () => window.clearTimeout(timer);
//   }, [keyword]);

//   // 筛选条件变了就回到第一页：停在第 5 页看筛选结果会直接是空页
//   useEffect(() => {
//     setDocPage(1);
//   }, [statusFilter, keywordQuery, docPageSize]);

//   const processingIds = useMemo(
//     () => data.filter((d) => PROCESSING_STATES.includes(d.status)).map((d) => d.docId),
//     [data]
//   );
//   const processingKey = processingIds.join(',');

//   useEffect(() => {
//     if (!processingKey) return;
//     const ids = processingKey.split(',');
//     let cancelled = false;

//     const tick = async () => {
//       const results = await Promise.all(
//         ids.map((docId) =>
//           http.get<IndexStatus>(`/documents/${docId}/index-status`).catch(() => null)
//         )
//       );
//       if (cancelled) return;

//       const patch: Record<string, IndexStatus> = {};
//       results.forEach((r, i) => {
//         if (r) patch[ids[i]] = r;
//       });
//       setProgressMap((prev) => ({ ...prev, ...patch }));

//       const allDone = results.every(
//         (r) => r && (r.status === 'READY' || r.status === 'FAILED')
//       );
//       if (allDone) void fetchData();
//     };

//     void tick();
//     const timer = window.setInterval(() => void tick(), 3000);
//     return () => {
//       cancelled = true;
//       window.clearInterval(timer);
//     };
//   }, [processingKey, fetchData]);

//   const readyCount = kbStats?.readyDocs ?? data.filter((d) => d.status === 'READY').length;
//   const failedCount = kbStats?.failedDocs ?? data.filter((d) => d.status === 'FAILED').length;
//   const processingCount =
//     kbStats?.processingDocs ?? data.filter((d) => PROCESSING_STATES.includes(d.status)).length;
//   // 全库口径优先用 stats 端点；拿不到时只有在「无筛选」下才能用列表总数充当
//   const totalDocs = kbStats?.totalDocs ?? (statusFilter === 'ALL' ? total : null);
//   const hasFailed = failedCount > 0;

//   // 筛选与搜索已下推服务端（fetchData 里带 status/keyword），本地不再过滤：
//   // 本地过滤只能过滤当前页，条数与页数都会失真

//   const handleDelete = useCallback(async (docId: string) => {
//     let content = '删除后，该文档及所有相关的切片将被永久移除，确定要继续吗？';
//     try {
//       const impact: DocumentImpact = await getDocumentImpact(docId);
//       const parts: string[] = [];
//       if (impact.chunkCount > 0) {
//         parts.push(`${impact.chunkCount} 个切片与 ${impact.vectorCount} 个向量`);
//       }
//       let text = `将删除文档《${impact.documentName}》`;
//       if (parts.length > 0) text += `，同时移除 ${parts.join('、')}`;
//       if (impact.boundAgentCount > 0) {
//         text += `。该知识库已被 ${impact.boundAgentCount} 个 Agent 绑定，删除后这些 Agent 将不再召回此库内容`;
//       }
//       content = `${text}。确定要继续吗？`;
//     } catch (e) {
//       console.error('查询删除影响失败，使用默认提示', e);
//     }

//     ConfirmDelete(
//       async () => {
//         try {
//           await http.delete(`/documents/${docId}`);
//           message.success('删除成功');
//           setSelectedDocIds((prev) => prev.filter((k) => k !== docId));
//           void fetchData();
//         } catch (error) {
//           console.error('删除文档失败', error);
//         }
//       },
//       '确认删除该文档？',
//       content
//     );
//   }, [fetchData]);

//   const selectedReparsableCount = useMemo(
//     () => data.filter(
//       (d) => selectedDocIds.includes(d.docId) && REPARSEABLE_STATES.includes(d.status)
//     ).length,
//     [data, selectedDocIds]
//   );

//   const selectedCount = selectedDocIds.length;
//   /**
//    * 只有全部选中项都能重建才能批量重解析；否则会有一堆 44002 的无效请求。
//    * 「解析中」的文档不能重建（Job 在途），所以它们不在 REPARSEABLE_STATES 里。
//    */
//   const canBatchReparse =
//     selectedCount > 0 && selectedReparsableCount === selectedCount;
//   /** 选中的文档里有没有就绪态（有就意味着要覆盖手工编辑，必须确认） */
//   const selectedHasReady = useMemo(
//     () => data.some((d) => selectedDocIds.includes(d.docId) && d.status === 'READY'),
//     [data, selectedDocIds]
//   );

//   const handleBatchDelete = useCallback(() => {
//     if (selectedCount === 0) return;
//     ConfirmDelete(
//       async () => {
//         try {
//           const res = await batchDeleteDocuments(id as string, selectedDocIds.map(String));
//           if (res.failed > 0) {
//             message.warning(`批量删除完成：${res.succeeded} 成功，${res.failed} 失败`);
//           } else {
//             message.success('批量删除成功');
//           }
//           setSelectedDocIds([]);
//           void fetchData();
//         } catch (error) {
//           console.error('批量删除失败', error);
//         }
//       },
//       `确认删除 ${selectedCount} 个文档？`,
//       `将删除所选的 ${selectedCount} 个文档，以及它们的切片与向量。确定要继续吗？`
//     );
//   }, [id, selectedCount, selectedDocIds, fetchData]);

//   /** 批量重建时的统一切分策略：null = 不指定（各自沿用自己的快照） */
//   const [batchChunkConfig, setBatchChunkConfig] = useState<ChunkConfigValue | null>(null);
//   /** 批量重解析的解析配置覆盖：null = 各文档沿用原快照 */
//   const [batchParseConfig, setBatchParseConfig] = useState<ParseConfigValue | null>(null);

//   const handleBatchReparse = useCallback(async () => {
//     if (selectedCount === 0) return;
//     try {
//       // 只在选中了就绪态文档时声明「确认覆盖」：
//       // 用户已经在批量确认弹窗里看到并接受了覆盖后果
//       const draft = batchChunkConfig;
//       const payload = draft ? chunkConfigForRequest(draft) : null;
//       const res = await batchReparseDocuments(
//         id as string,
//         selectedDocIds.map(String),
//         selectedHasReady,
//         payload,
//         batchParseConfig
//       );
//       if (res.failed > 0) {
//         const firstError = res.items?.find((it) => !it.success)?.message;
//         message.warning(
//           `批量重解析完成：${res.succeeded} 成功，${res.failed} 失败${firstError ? `（${firstError}）` : ''}`
//         );
//       } else {
//         message.success('批量重解析成功');
//       }
//       setSelectedDocIds([]);
//       void fetchData();
//     } catch (error) {
//       console.error('批量重解析失败', error);
//     }
//   }, [id, selectedCount, selectedDocIds, selectedHasReady, batchChunkConfig, batchParseConfig, fetchData]);

//   /** 批量重解析的确认弹窗：选中有就绪态时必须告知会覆盖手工编辑 */
//   const [batchReparseOpen, setBatchReparseOpen] = useState(false);
//   const confirmBatchReparse = useCallback(() => {
//     setBatchReparseOpen(false);
//     void handleBatchReparse();
//   }, [handleBatchReparse]);

//   const openRetrieveConfig = useCallback(() => {
//     if (!kbInfo) return;
//     setRetrieveDraft({
//       topK: kbInfo.defaultTopK ?? null,
//       scoreThreshold: kbInfo.defaultScoreThreshold ?? null,
//       hybridAlpha: kbInfo.hybridAlpha ?? null,
//     });
//     setRetrieveConfigOpen(true);
//   }, [kbInfo]);

//   const saveRetrieveConfig = useCallback(async () => {
//     if (!kbInfo) return;
//     try {
//       setRetrieveSaving(true);
//       // 全量覆盖语义：三项一起发，null 就是「清空 → 继承全局」
//       await http.put(`/knowledge-bases/${kbInfo.kbId}/retrieve-config`, {
//         topK: retrieveDraft.topK,
//         scoreThreshold: retrieveDraft.scoreThreshold,
//         hybridAlpha: retrieveDraft.hybridAlpha,
//       });
//       message.success('检索配置已保存');
//       setRetrieveConfigOpen(false);
//       void fetchData();
//     } catch (error) {
//       console.error('保存检索配置失败', error);
//     } finally {
//       setRetrieveSaving(false);
//     }
//   }, [kbInfo, retrieveDraft, fetchData]);

//   /**
//    * 清空库级检索配置：恢复继承全局默认。
//    *
//    * ⚠️ 该端点是全量覆盖语义（传 null = 清空），所以要把三项一起传 null，
//    * 漏传某项等于把那一项也清掉。
//    */
//   const clearRetrieveConfig = useCallback(async () => {
//     if (!kbInfo) return;
//     try {
//       setRetrieveSaving(true);
//       await http.put(`/knowledge-bases/${kbInfo.kbId}/retrieve-config`, {
//         topK: null,
//         scoreThreshold: null,
//         hybridAlpha: null,
//       });
//       message.success('已恢复全局默认');
//       setRetrieveConfigOpen(false);
//       void fetchData();
//     } catch (error) {
//       console.error('清空检索配置失败', error);
//     } finally {
//       setRetrieveSaving(false);
//     }
//   }, [kbInfo, fetchData]);

//   /**
//    * 打开库级切片配置弹窗：预填当前库级配置（没配过就展示全局默认档）。
//    */
//   const openChunkConfig = useCallback(() => {
//     if (!kbInfo) return;
//     const current = kbInfo.chunkConfig;
//     setChunkConfigDraft(
//       current
//         ? {
//             strategy: current.strategy,
//             chunkSize: current.chunkSize ?? 500,
//             overlap: current.overlap ?? 50,
//             boundary: current.boundary ?? 'char',
//           }
//         : CHUNK_CONFIG_DEFAULTS
//     );
//     setChunkConfigOpen(true);
//   }, [kbInfo]);

//   /**
//    * 保存库级默认切片配置。
//    *
//    * 只影响**新登记**的文档；存量文档要换策略得显式重新解析
//    * （后端会把实际生效的配置存成文档快照）。
//    */
//   const saveChunkConfig = useCallback(async () => {
//     if (!kbInfo) return;
//     try {
//       setChunkConfigSaving(true);
//       const draft = chunkConfigDraft;
//       await http.put(`/knowledge-bases/${kbInfo.kbId}/chunk-config`, {
//         ...chunkConfigForRequest(draft),
//       });
//       message.success('切片配置已保存');
//       setChunkConfigOpen(false);
//       void fetchData();
//     } catch (error) {
//       console.error('保存切片配置失败', error);
//     } finally {
//       setChunkConfigSaving(false);
//     }
//   }, [kbInfo, chunkConfigDraft, fetchData]);

//   /** 清空库级默认：恢复「新登记文档走全局默认档」 */
//   const clearChunkConfig = useCallback(async () => {    if (!kbInfo) return;
//     try {
//       setChunkConfigSaving(true);
//       await http.put(`/knowledge-bases/${kbInfo.kbId}/chunk-config`, {});
//       message.success('已恢复全局默认');
//       setChunkConfigOpen(false);
//       void fetchData();
//     } catch (error) {
//       console.error('清空切片配置失败', error);
//     } finally {
//       setChunkConfigSaving(false);
//     }
//   }, [kbInfo, fetchData]);

//   /**
//    * 打开库级解析配置弹窗：预填当前库级配置（没配过 = 全关）。
//    */
//   const openParseConfig = useCallback(() => {
//     if (!kbInfo) return;
//     setParseConfigDraft(kbInfo.parseConfig ?? PARSE_CONFIG_DEFAULTS);
//     setParseConfigOpen(true);
//   }, [kbInfo]);

//   /**
//    * 保存库级解析配置。
//    *
//    * 只影响**新登记**的文档；存量文档要生效得显式重新解析
//    * （后端会把实际生效的配置存成文档快照）。
//    */
//   const saveParseConfig = useCallback(async () => {
//     if (!kbInfo) return;
//     try {
//       setParseConfigSaving(true);
//       await http.put(`/knowledge-bases/${kbInfo.kbId}/parse-config`, parseConfigDraft);
//       message.success('解析配置已保存');
//       setParseConfigOpen(false);
//       void fetchData();
//     } catch (error) {
//       console.error('保存解析配置失败', error);
//     } finally {
//       setParseConfigSaving(false);
//     }
//   }, [kbInfo, parseConfigDraft, fetchData]);

//   /** 清空库级解析配置：恢复「全关」（与上线前一致） */
//   const clearParseConfig = useCallback(async () => {
//     if (!kbInfo) return;
//     try {
//       setParseConfigSaving(true);
//       await http.put(`/knowledge-bases/${kbInfo.kbId}/parse-config`, {});
//       message.success('已恢复默认（全关）');
//       setParseConfigOpen(false);
//       void fetchData();
//     } catch (error) {
//       console.error('清空解析配置失败', error);
//     } finally {
//       setParseConfigSaving(false);
//     }
//   }, [kbInfo, fetchData]);

//   /**
//    * 2.16 重新解析：失败态直接重建；就绪态会覆盖手工编辑过的切片，必须二次确认。
//    *
//    * 后端契约：READY 文档必须带 confirmOverwrite=true，否则返回 44002。
//    */
//   const [reparseTarget, setReparseTarget] = useState<{ docId: string; status: string } | null>(
//     null
//   );
//   /** 重解析时的切片策略覆盖：null = 不指定（沿用文档快照 → 库级默认） */
//   const [reparseChunkConfig, setReparseChunkConfig] = useState<ChunkConfigValue | null>(null);
//   /** 重解析时的解析配置覆盖：null = 不指定（沿用文档快照 → 库级默认） */
//   const [reparseParseConfig, setReparseParseConfig] = useState<ParseConfigValue | null>(null);

//   const doReparse = useCallback(async (docId: string, overwrite: boolean) => {
//     try {
//       const body: Record<string, unknown> = {};
//       if (overwrite) {
//         body.confirmOverwrite = true;
//       }
//       const draft = reparseChunkConfig;
//       const chunkPayload = draft ? chunkConfigForRequest(draft) : null;
//       if (chunkPayload) {
//         body.chunkConfig = chunkPayload;
//       }
//       const parseDraft = reparseParseConfig;
//       if (parseDraft) {
//         body.parseConfig = parseDraft;
//       }
//       await http.post(`/documents/${docId}/reparse`, body);
//       message.success('已提交重新解析');
//       void fetchData();
//     } catch (error) {
//       console.error('重新解析失败', error);
//     }
//   }, [fetchData, reparseChunkConfig, reparseParseConfig]);

//   const handleReparse = useCallback((docId: string, status: string) => {
//     // 统一走弹窗：弹窗里可以顺带改切分策略（文档级覆盖）
//     setReparseTarget({ docId, status });
//     setReparseChunkConfig(null);
//   }, []);

//   const columns: ColumnsType<DocItem> = useMemo(() => {
//     const cols: ColumnsType<DocItem> = [
//       {
//         title: '文档名称',
//         dataIndex: 'originalName',
//         key: 'originalName',
//         ellipsis: true,
//         render: (name: string, record) => (
//           <Link
//             className="kb-document-link"
//             to={`/app/knowledge/documents/${record.docId}/chunks?kbId=${id}`}
//             title={name}
//           >
//             <FileTextOutlined />
//             <span>{name}</span>
//           </Link>
//         ),
//       },
//       {
//         title: '格式',
//         dataIndex: 'fileType',
//         key: 'fileType',
//         width: 82,
//         render: (type: string) => (
//           <Tag bordered={false} color="blue">
//             {type ? type.toUpperCase() : '未知'}
//           </Tag>
//         ),
//       },
//       {
//         title: '大小',
//         dataIndex: 'fileSize',
//         key: 'fileSize',
//         width: 100,
//         render: formatSize,
//       },
//       {
//         title: '解析状态',
//         dataIndex: 'status',
//         key: 'status',
//         width: 145,
//         render: (_: unknown, record) => {
//           const st = DOC_STATUS[record.status] || { label: record.status };
//           const prog = progressMap[record.docId]?.progress;

//           if (record.status === 'EMBEDDING') {
//             const done = prog?.embeddedChunks ?? 0;
//             const all = prog?.totalChunks ?? 0;
//             const pct = all > 0 ? Math.round((done / all) * 100) : 0;
//             return (
//               <div style={{ minWidth: 100 }}>
//                 <Tag color={st.color} bordered={false}>{st.label}</Tag>
//                 <Progress
//                   percent={pct}
//                   size="small"
//                   showInfo={false}
//                   strokeColor={token.colorPrimary}
//                   style={{ margin: '2px 0' }}
//                 />
//                 <Text type="secondary" style={{ fontSize: 11 }}>
//                   {done}/{all || '?'} 切片
//                 </Text>
//               </div>
//             );
//           }
//           return <Tag color={st.color} bordered={false}>{st.label}</Tag>;
//         },
//       },
//       {
//         title: '切片数',
//         dataIndex: 'totalChunks',
//         key: 'totalChunks',
//         width: 82,
//         render: (n: number) => (
//           <span style={{ fontVariantNumeric: 'tabular-nums' }}>{n ?? 0}</span>
//         ),
//       },
//     ];

//     if (hasFailed) {
//       cols.push({
//         title: '失败原因',
//         dataIndex: 'failedReason',
//         key: 'failedReason',
//         width: 190,
//         ellipsis: true,
//         render: (reason: string | null, record) =>
//           record.status === 'FAILED' ? (
//             <Tooltip title={`${record.errorStage || ''} ${reason || ''}`.trim()}>
//               <Text type="danger">{reason || record.errorStage || '未知'}</Text>
//             </Tooltip>
//           ) : '-',
//       });
//     }

//     cols.push(
//       {
//         title: '上传时间',
//         dataIndex: 'createdAt',
//         key: 'createdAt',
//         width: 145,
//         render: formatDate,
//       },
//       {
//         title: '最后处理',
//         dataIndex: 'updatedAt',
//         key: 'updatedAt',
//         width: 145,
//         render: (iso?: string | null) => formatDate(iso),
//       },
//       {
//         title: '操作',
//         key: 'action',
//         width: 190,
//         fixed: 'right',
//         render: (_, record) => (
//           <Space size={2}>
//             <Button
//               type="link"
//               size="small"
//               onClick={() => navigate(
//                 `/app/knowledge/documents/${record.docId}/chunks?kbId=${id}`
//               )}
//             >
//               切片
//             </Button>
//             {REPARSEABLE_STATES.includes(record.status) && (
//               <Button
//                 type="link"
//                 size="small"
//                 onClick={() => handleReparse(record.docId, record.status)}
//               >
//                 重解析
//               </Button>
//             )}
//             <Button
//               type="link"
//               size="small"
//               danger
//               onClick={() => handleDelete(record.docId)}
//             >
//               删除
//             </Button>
//           </Space>
//         ),
//       }
//     );

//     return cols;
//   }, [
//     hasFailed, progressMap, token.colorPrimary, navigate, id,
//     handleDelete, handleReparse,
//   ]);

//   const modelDisabled =
//     modelInfo?.status !== undefined && modelInfo.status !== 'active';
//   const modelLabel = modelInfo ? modelInfo.name : kbInfo?.embeddingModel || '未记录';
//   const kbDim = kbInfo?.embeddingDim ?? null;
//   const modelDim = modelInfo?.embeddingDim ?? null;

//   const modelHint = modelInfo
//     ? `${modelInfo.modelName}` +
//       (kbDim ? ` · 本库 ${kbDim} 维` : modelDim ? ` · ${modelDim} 维` : '') +
//       (kbDim && modelDim && kbDim !== modelDim
//         ? `（模型默认 ${modelDim} 维）`
//         : '')
//     : kbDim
//       ? `${kbDim} 维（快照，未核验）`
//       : undefined;

//   const stats = [
//     {
//       label: '文档总数',
//       value: totalDocs === null ? '-' : String(totalDocs),
//       hint:
//         totalDocs === null
//           ? '筛选中，总数以库统计为准'
//           : processingCount > 0
//             ? `${processingCount} 个处理中`
//             : '知识库内全部文档',
//       icon: <FileTextOutlined />,
//       color: token.colorPrimary,
//     },
//     {
//       label: '已就绪',
//       value: `${readyCount}/${totalDocs ?? '-'}`,
//       hint: failedCount > 0 ? `${failedCount} 个失败` : '仅统计 READY 状态',
//       icon: <CheckCircleOutlined />,
//       color: failedCount > 0 ? token.colorError : token.colorSuccess,
//     },
//     {
//       label: '切片 / 向量',
//       value: `${kbStats?.totalChunks ?? 0} / ${kbStats?.totalVectors ?? 0}`,
//       hint: kbStats
//         ? `${kbStats.enabledChunks} 个启用 · ${kbStats.totalChunkChars} 字符`
//         : '暂无统计数据',
//       icon: <DatabaseOutlined />,
//       color: token.colorInfo,
//     },
//     {
//       label: '向量模型',
//       value: modelLabel,
//       hint: modelDisabled ? '模型已停用，检索不可用' : modelHint || '模型信息',
//       icon: <ExperimentOutlined />,
//       color: modelDisabled ? token.colorError : token.colorPrimary,
//       danger: modelDisabled,
//     },
//   ];

//   const cardStyle: React.CSSProperties = {
//     border: `1px solid ${token.colorBorderSecondary}`,
//     borderRadius: 12,
//     background: token.colorBgContainer,
//   };

//   return (
//     <div className="knowledge-detail-page" style={{ color: token.colorText }}>
//       <style>{`
//         .knowledge-detail-page .kb-document-link {
//           display: inline-flex;
//           align-items: center;
//           gap: 9px;
//           min-width: 0;
//           color: ${token.colorText};
//           font-weight: 500;
//           text-decoration: none;
//         }
//         .knowledge-detail-page .kb-document-link:hover {
//           color: ${token.colorPrimary};
//         }
//         .knowledge-detail-page .kb-document-link span {
//           overflow: hidden;
//           text-overflow: ellipsis;
//           white-space: nowrap;
//         }
//         .knowledge-detail-page .ant-table-wrapper {
//           border: 1px solid ${token.colorBorderSecondary};
//           border-radius: 10px;
//           overflow: hidden;
//         }
//         .knowledge-detail-page .ant-table-thead > tr > th {
//           font-size: 12px;
//           font-weight: 600;
//           color: ${token.colorTextSecondary};
//           background: ${token.colorFillQuaternary};
//         }
//         .knowledge-detail-page .ant-table-tbody > tr > td {
//           padding-top: 13px;
//           padding-bottom: 13px;
//         }
//         .knowledge-detail-page .ant-table-tbody > tr:hover > td {
//           background: ${token.colorPrimaryBg} !important;
//         }
//         .knowledge-detail-page .kb-stat-card {
//           transition: border-color .2s ease, transform .2s ease;
//         }
//         .knowledge-detail-page .kb-stat-card:hover {
//           border-color: ${token.colorPrimaryBorder};
//           transform: translateY(-2px);
//         }
//         .knowledge-detail-page .kb-section-title {
//           font-size: 15px;
//           font-weight: 600;
//           color: ${token.colorText};
//         }
//         @media (max-width: 768px) {
//           .knowledge-detail-page .kb-header-actions {
//             width: 100%;
//           }
//           .knowledge-detail-page .kb-header-actions > * {
//             flex: 1;
//           }
//         }
//       `}</style>

//       {/* 页面头部 */}
//       <div
//         style={{
//           display: 'flex',
//           alignItems: 'center',
//           gap: 12,
//           marginBottom: 8,
//           flexWrap: 'wrap',
//         }}
//       >
//         <Button
//           type="text"
//           icon={<ArrowLeftOutlined />}
//           onClick={() => navigate('/app/knowledge')}
//           aria-label="返回知识库列表"
//           style={{ color: token.colorTextSecondary }}
//         />

//         {kbInfo && (
//           <KbIconView
//             iconType={kbInfo.iconType}
//             iconValue={kbInfo.iconValue}
//             size={38}
//             muted={kbInfo.status !== 'ACTIVE'}
//           />
//         )}

//         <div style={{ flex: 1, minWidth: 180 }}>
//           <div style={{ display: 'flex', alignItems: 'center', gap: 10, flexWrap: 'wrap' }}>
//             <Title level={3} style={{ margin: 0, fontSize: 22 }}>
//               {kbInfo?.name || '知识库详情'}
//             </Title>
//             {kbInfo?.status && (
//               <Tag
//                 color={kbInfo.status === 'ACTIVE' ? 'success' : 'default'}
//                 bordered={false}
//               >
//                 {kbInfo.status === 'ACTIVE' ? '运行中' : '已停用'}
//               </Tag>
//             )}
//           </div>
//           <Text type="secondary" style={{ fontSize: 13 }}>
//             {kbInfo?.description || '暂无知识库描述'}
//           </Text>
//         </div>
//       </div>

//       {loading && !kbInfo ? (
//         <LoadingState mode="page" />
//       ) : kbUnavailable ? (
//         <EmptyState
//           type="custom"
//           title="该知识库已停用"
//           description="停用后该库不再参与检索召回，但文档与切片仍完整保留。可回到列表页重新启用。"
//           action={
//             <Button type="primary" onClick={() => navigate('/app/knowledge')}>
//               返回知识库列表
//             </Button>
//           }
//         />
//       ) : loadFailed ? (
//         <ErrorState type="network" onRetry={() => void fetchData()} />
//       ) : (
//         <>
//           {/* 统计概览 */}
//           <div style={{ marginTop: 22, marginBottom: 24 }}>
//             <div style={{ marginBottom: 12 }}>
//               <Text className="kb-section-title">知识库概览</Text>
//               <Text type="secondary" style={{ marginLeft: 10, fontSize: 12 }}>
//                 当前知识库的运行与索引情况
//               </Text>
//             </div>

//             <Row gutter={[12, 12]}>
//               {stats.map((s) => (
//                 <Col xs={24} sm={12} xl={6} key={s.label}>
//                   <div
//                     className="kb-stat-card"
//                     style={{
//                       ...cardStyle,
//                       padding: '17px 18px',
//                       minHeight: 112,
//                     }}
//                   >
//                     <div style={{ display: 'flex', alignItems: 'center', gap: 8 }}>
//                       <span
//                         style={{
//                           color: s.color,
//                           background: token.colorFillQuaternary,
//                           borderRadius: 8,
//                           width: 30,
//                           height: 30,
//                           display: 'inline-flex',
//                           alignItems: 'center',
//                           justifyContent: 'center',
//                           fontSize: 15,
//                         }}
//                       >
//                         {s.icon}
//                       </span>
//                       <Text type="secondary" style={{ fontSize: 13 }}>
//                         {s.label}
//                       </Text>
//                     </div>
//                     <div
//                       style={{
//                         marginTop: 10,
//                         fontSize: 23,
//                         fontWeight: 600,
//                         lineHeight: 1.25,
//                         color: s.danger ? token.colorError : token.colorText,
//                         overflow: 'hidden',
//                         textOverflow: 'ellipsis',
//                         whiteSpace: 'nowrap',
//                       }}
//                       title={s.value}
//                     >
//                       {s.value}
//                     </div>
//                     <Text
//                       type="secondary"
//                       style={{
//                         display: 'block',
//                         fontSize: 11,
//                         marginTop: 5,
//                         color: s.danger ? token.colorError : undefined,
//                       }}
//                       ellipsis
//                     >
//                       {s.hint}
//                     </Text>
//                   </div>
//                 </Col>
//               ))}
//             </Row>
//           </div>

//           {/* 检索配置 */}
//           <div
//             style={{
//               ...cardStyle,
//               padding: '16px 18px',
//               marginBottom: 24,
//             }}
//           >
//             <div
//               style={{
//                 display: 'flex',
//                 alignItems: 'center',
//                 justifyContent: 'space-between',
//                 gap: 16,
//                 flexWrap: 'wrap',
//               }}
//             >
//               <div style={{ display: 'flex', alignItems: 'center', gap: 12 }}>
//                 <div
//                   style={{
//                     width: 36,
//                     height: 36,
//                     borderRadius: 9,
//                     background: token.colorPrimaryBg,
//                     color: token.colorPrimary,
//                     display: 'flex',
//                     alignItems: 'center',
//                     justifyContent: 'center',
//                   }}
//                 >
//                   <SettingOutlined />
//                 </div>
//                 <div>
//                   <div className="kb-section-title">检索配置</div>
//                   <Text type="secondary" style={{ fontSize: 12 }}>
//                     控制知识库检索时的召回数量与相似度要求
//                   </Text>
//                 </div>
//               </div>
//               <Button onClick={openRetrieveConfig}>编辑配置</Button>
//             </div>

//             <Row gutter={[12, 10]} style={{ marginTop: 16 }}>
//               <Col xs={12} sm={8}>
//                 <div style={{ background: token.colorFillQuaternary, borderRadius: 8, padding: '10px 12px' }}>
//                   <Text type="secondary" style={{ fontSize: 12 }}>召回数量</Text>
//                   <div style={{ fontSize: 17, fontWeight: 600, marginTop: 3 }}>
//                     {kbInfo?.effectiveTopK ?? 5} 条
//                   </div>
//                 </div>
//               </Col>
//               <Col xs={12} sm={8}>
//                 <div style={{ background: token.colorFillQuaternary, borderRadius: 8, padding: '10px 12px' }}>
//                   <Text type="secondary" style={{ fontSize: 12 }}>相似度阈值</Text>
//                   <div style={{ fontSize: 17, fontWeight: 600, marginTop: 3 }}>
//                     {kbInfo?.effectiveMinScore ?? 0.35}
//                   </div>
//                 </div>
//               </Col>
//               <Col xs={12} sm={8}>
//                 <div style={{ background: token.colorFillQuaternary, borderRadius: 8, padding: '10px 12px' }}>
//                   <Text type="secondary" style={{ fontSize: 12 }}>混合检索 α</Text>
//                   <div style={{ fontSize: 17, fontWeight: 600, marginTop: 3 }}>
//                     {kbInfo?.effectiveHybridAlpha ?? 0}
//                   </div>
//                 </div>
//               </Col>
//               <Col xs={24} sm={8}>
//                 <div style={{ background: token.colorFillQuaternary, borderRadius: 8, padding: '10px 12px' }}>
//                   <Text type="secondary" style={{ fontSize: 12 }}>配置来源</Text>
//                   <div style={{ marginTop: 5 }}>
//                     <Tag
//                       color={
//                         kbInfo?.defaultTopK == null &&
//                         kbInfo?.defaultScoreThreshold == null
//                           ? 'default'
//                           : 'blue'
//                       }
//                       bordered={false}
//                     >
//                       {kbInfo?.defaultTopK == null &&
//                       kbInfo?.defaultScoreThreshold == null
//                         ? '继承全局默认'
//                         : '本库自定义'}
//                     </Tag>
//                   </div>
//                 </div>
//               </Col>
//             </Row>

//             <Text type="secondary" style={{ display: 'block', marginTop: 12, fontSize: 11 }}>
//               优先级：请求参数 &gt; Agent 绑定时的设置 &gt; 本库配置 &gt; 全局默认
//             </Text>
//           </div>

//           {/* 切片配置（库级默认） */}
//           <div
//             style={{
//               ...cardStyle,
//               padding: '16px 18px',
//               marginBottom: 24,
//             }}
//           >
//             <div
//               style={{
//                 display: 'flex',
//                 alignItems: 'center',
//                 justifyContent: 'space-between',
//                 gap: 16,
//                 flexWrap: 'wrap',
//               }}
//             >
//               <div style={{ display: 'flex', alignItems: 'center', gap: 12 }}>
//                 <div
//                   style={{
//                     width: 36,
//                     height: 36,
//                     borderRadius: 9,
//                     background: token.colorPrimaryBg,
//                     color: token.colorPrimary,
//                     display: 'flex',
//                     alignItems: 'center',
//                     justifyContent: 'center',
//                   }}
//                 >
//                   <DatabaseOutlined />
//                 </div>
//                 <div>
//                   <div className="kb-section-title">切片配置</div>
//                   <Text type="secondary" style={{ fontSize: 12 }}>
//                     决定文档被切成什么样子：默认按字符切，结构感知档按标题与段落切
//                   </Text>
//                 </div>
//               </div>
//               <Button onClick={openChunkConfig}>编辑配置</Button>
//             </div>

//             <Row gutter={[12, 10]} style={{ marginTop: 16 }}>
//               <Col xs={12} sm={8}>
//                 <div style={{ background: token.colorFillQuaternary, borderRadius: 8, padding: '10px 12px' }}>
//                   <Text type="secondary" style={{ fontSize: 12 }}>切分策略</Text>
//                   <div style={{ fontSize: 17, fontWeight: 600, marginTop: 3 }}>
//                     {STRATEGY_LABEL[kbInfo?.chunkConfig?.strategy ?? 'default']}
//                   </div>
//                 </div>
//               </Col>
//               <Col xs={12} sm={8}>
//                 <div style={{ background: token.colorFillQuaternary, borderRadius: 8, padding: '10px 12px' }}>
//                   <Text type="secondary" style={{ fontSize: 12 }}>切片长度 / 重叠</Text>
//                   <div style={{ fontSize: 17, fontWeight: 600, marginTop: 3 }}>
//                     {kbInfo?.chunkConfig?.chunkSize ?? 500} / {kbInfo?.chunkConfig?.overlap ?? 50}
//                   </div>
//                 </div>
//               </Col>
//               <Col xs={24} sm={8}>
//                 <div style={{ background: token.colorFillQuaternary, borderRadius: 8, padding: '10px 12px' }}>
//                   <Text type="secondary" style={{ fontSize: 12 }}>配置来源</Text>
//                   <div style={{ marginTop: 5 }}>
//                     <Tag color={kbInfo?.chunkConfig ? 'blue' : 'default'} bordered={false}>
//                       {kbInfo?.chunkConfig ? '本库自定义' : '继承全局默认'}
//                     </Tag>
//                   </div>
//                 </div>
//               </Col>
//             </Row>

//             <Text type="secondary" style={{ display: 'block', marginTop: 12, fontSize: 11 }}>
//               只影响新登记的文档；已登记的文档要换切法，需要在文档列表里「重解析」并显式指定策略
//             </Text>
//           </div>

//           {/* 解析配置（库级默认） */}
//           <div
//             style={{
//               ...cardStyle,
//               padding: '16px 18px',
//               marginBottom: 24,
//             }}
//           >
//             <div
//               style={{
//                 display: 'flex',
//                 alignItems: 'center',
//                 justifyContent: 'space-between',
//                 gap: 16,
//                 flexWrap: 'wrap',
//               }}
//             >
//               <div style={{ display: 'flex', alignItems: 'center', gap: 12 }}>
//                 <div
//                   style={{
//                     width: 36,
//                     height: 36,
//                     borderRadius: 9,
//                     background: token.colorPrimaryBg,
//                     color: token.colorPrimary,
//                     display: 'flex',
//                     alignItems: 'center',
//                     justifyContent: 'center',
//                   }}
//                 >
//                   <FileTextOutlined />
//                 </div>
//                 <div>
//                   <div className="kb-section-title">解析配置</div>
//                   <Text type="secondary" style={{ fontSize: 12 }}>
//                     清洗文档内容、给表格做自然语言版本、给向量补上下文
//                   </Text>
//                 </div>
//               </div>
//               <Button onClick={openParseConfig}>编辑配置</Button>
//             </div>

//             <Row gutter={[12, 10]} style={{ marginTop: 16 }}>
//               <Col xs={12} sm={8}>
//                 <div style={{ background: token.colorFillQuaternary, borderRadius: 8, padding: '10px 12px' }}>
//                   <Text type="secondary" style={{ fontSize: 12 }}>已开启的清洗项</Text>
//                   <div style={{ fontSize: 17, fontWeight: 600, marginTop: 3 }}>
//                     {parseConfigEnabledCount(kbInfo?.parseConfig)} / 5
//                   </div>
//                 </div>
//               </Col>
//               <Col xs={12} sm={8}>
//                 <div style={{ background: token.colorFillQuaternary, borderRadius: 8, padding: '10px 12px' }}>
//                   <Text type="secondary" style={{ fontSize: 12 }}>表格双版本</Text>
//                   <div style={{ marginTop: 5 }}>
//                     <Tag color={kbInfo?.parseConfig?.tableDualVersion ? 'blue' : 'default'} bordered={false}>
//                       {kbInfo?.parseConfig?.tableDualVersion ? '已开启' : '未开启'}
//                     </Tag>
//                   </div>
//                 </div>
//               </Col>
//               <Col xs={24} sm={8}>
//                 <div style={{ background: token.colorFillQuaternary, borderRadius: 8, padding: '10px 12px' }}>
//                   <Text type="secondary" style={{ fontSize: 12 }}>配置来源</Text>
//                   <div style={{ marginTop: 5 }}>
//                     <Tag color={kbInfo?.parseConfig ? 'blue' : 'default'} bordered={false}>
//                       {kbInfo?.parseConfig ? '本库自定义' : '全关（默认）'}
//                     </Tag>
//                   </div>
//                 </div>
//               </Col>
//             </Row>

//             <Text type="secondary" style={{ display: 'block', marginTop: 12, fontSize: 11 }}>
//               只影响新登记的文档；已登记的文档要生效，需要在文档列表里「重解析」。
//               页眉页脚清洗仅对 PDF 生效（其它格式没有页边界，判不出跨页重复）。
//             </Text>
//           </div>

//           {/* 文档管理 */}
//           <div style={{ marginBottom: 12 }}>
//             <div
//               style={{
//                 display: 'flex',
//                 alignItems: 'center',
//                 justifyContent: 'space-between',
//                 gap: 12,
//                 flexWrap: 'wrap',
//                 marginBottom: 14,
//               }}
//             >
//               <div>
//                 <Text className="kb-section-title">文档管理</Text>
//                 <Text type="secondary" style={{ marginLeft: 10, fontSize: 12 }}>
//                   管理文档、查看索引进度与切片内容
//                 </Text>
//               </div>
//               <Space size={8} className="kb-header-actions">
//                 <Button
//                   icon={<ExperimentOutlined />}
//                   onClick={() => navigate(`/app/knowledge/test/${id}`)}
//                 >
//                   检索测试
//                 </Button>
//                 <FileUploader
//                   type="file"
//                   buttonText="上传文档"
//                   silentSuccess
//                   onSuccess={async (fileInfo) => {
//                     try {
//                       const res = await http.post<{
//                         docId?: string;
//                         doc?: { docId: string };
//                       }>(
//                         `/knowledge-bases/${id}/documents`,
//                         {
//                           fileId: fileInfo.fileId,
//                           fileName: fileInfo.fileName,
//                           fileUrl: fileInfo.fileUrl,
//                         },
//                         { silent: true }
//                       );
//                       message.success('文档已登记，正在后台索引');
//                       const docId = res?.docId ?? res?.doc?.docId;
//                       if (docId) {
//                         window.setTimeout(() => void fetchData(), 800);
//                       }
//                     } catch (error) {
//                       if (error instanceof ApiError && error.code === 44005) {
//                         const dupDocId =
//                           (error.data as { docId?: string } | undefined)?.docId ??
//                           (error.data as { doc?: { docId?: string } } | undefined)?.doc?.docId;
//                         message.info(
//                           dupDocId
//                             ? '该文档已在此知识库中，未重复添加'
//                             : '该文档已在此知识库中，无需重复上传'
//                         );
//                         void fetchData();
//                         if (dupDocId) {
//                           setExpandedRowKeys((prev) =>
//                             prev.includes(dupDocId) ? prev : [...prev, dupDocId]
//                           );
//                         }
//                         return;
//                       }
//                       if (error instanceof ApiError) {
//                         message.error(error.message);
//                       } else {
//                         console.error('文档登记失败', error);
//                         message.error('上传失败，请重试');
//                       }
//                     }
//                     void fetchData();
//                   }}
//                 />
//               </Space>
//             </div>

//             {/* 搜索与筛选 */}
//             <div
//               style={{
//                 ...cardStyle,
//                 padding: 12,
//                 marginBottom: 12,
//                 display: 'flex',
//                 alignItems: 'center',
//                 gap: 10,
//                 flexWrap: 'wrap',
//               }}
//             >
//               <Input
//                 allowClear
//                 prefix={<SearchOutlined style={{ color: token.colorTextQuaternary }} />}
//                 placeholder="搜索文档名称..."
//                 value={keyword}
//                 onChange={(e) => setKeyword(e.target.value)}
//                 style={{ width: 260, maxWidth: '100%' }}
//               />
//               <Select
//                 value={statusFilter}
//                 onChange={setStatusFilter}
//                 options={STATUS_FILTERS}
//                 style={{ width: 130 }}
//               />
//               <Text type="secondary" style={{ fontSize: 12 }}>
//                 {statusFilter === 'ALL' && !keywordQuery
//                   ? `共 ${total} 条`
//                   : `筛选出 ${total} 条`}
//               </Text>
//               <Tooltip title="刷新列表">
//                 <Button
//                   type="text"
//                   icon={<ReloadOutlined spin={loading} />}
//                   onClick={() => void fetchData()}
//                   aria-label="刷新列表"
//                   style={{ marginLeft: 'auto' }}
//                 />
//               </Tooltip>
//             </div>
//           </div>

//           {/* 批量操作 */}
//           {selectedCount > 0 && (
//             <div
//               style={{
//                 display: 'flex',
//                 alignItems: 'center',
//                 gap: 10,
//                 marginBottom: 12,
//                 padding: '10px 14px',
//                 background: token.colorPrimaryBg,
//                 border: `1px solid ${token.colorPrimaryBorder}`,
//                 borderRadius: 9,
//                 flexWrap: 'wrap',
//               }}
//             >
//               <Text strong style={{ fontSize: 13, color: token.colorPrimary }}>
//                 已选择 {selectedCount} 项
//               </Text>
//               <div style={{ width: 1, height: 18, background: token.colorBorder }} />
//               <Tooltip
//                 title={
//                   canBatchReparse
//                     ? undefined
//                     : '仅失败或已就绪的文档可重新解析（处理中的文档正在索引，不能重建）'
//                 }
//               >
//                 <span>
//                   <Button
//                     size="small"
//                     disabled={!canBatchReparse}
//                     onClick={() => setBatchReparseOpen(true)}
//                   >
//                     批量重新解析
//                   </Button>
//                 </span>
//               </Tooltip>
//               <Button size="small" danger onClick={handleBatchDelete}>
//                 批量删除
//               </Button>
//               <Button
//                 size="small"
//                 type="text"
//                 onClick={() => setSelectedDocIds([])}
//                 style={{ marginLeft: 'auto' }}
//               >
//                 取消选择
//               </Button>
//             </div>
//           )}

//           <Table
//             columns={columns}
//             dataSource={data}
//             rowKey="docId"
//             loading={loading}
//             rowSelection={{
//               selectedRowKeys: selectedDocIds,
//               onChange: setSelectedDocIds,
//             }}
//             scroll={{ x: 'max-content' }}
//             size="middle"
//             pagination={{
//               // 服务端分页：页码、每页条数都受控，不能用 antd 的本地分页
//               current: docPage,
//               pageSize: docPageSize,
//               total: total,
//               showSizeChanger: true,
//               pageSizeOptions: ['10', '20', '50', '100'],
//               onChange: (page, size) => {
//                 setDocPage(page);
//                 if (size !== docPageSize) setDocPageSize(size);
//               },
//               showTotal: (t, range) => `第 ${range[0]}-${range[1]} 条 / 共 ${t} 条`,
//             }}
//             locale={{
//               emptyText:
//                 statusFilter === 'ALL' && !keyword.trim() ? (
//                   <EmptyState
//                     type="upload"
//                     action={
//                       <Text type="secondary" style={{ fontSize: 13 }}>
//                         使用右上角「上传文档」添加 PDF / DOCX / Markdown / TXT
//                       </Text>
//                     }
//                   />
//                 ) : (
//                   <EmptyState
//                     type="search"
//                     description="没有找到符合条件的文档，请调整搜索词或筛选条件"
//                   />
//                 ),
//             }}
//             expandable={{
//               expandedRowKeys,
//               onExpandedRowsChange: (keys) =>
//                 setExpandedRowKeys(keys as React.Key[]),
//               expandedRowRender: (record) => (
//                 <div
//                   style={{
//                     display: 'flex',
//                     gap: 24,
//                     flexWrap: 'wrap',
//                     fontSize: 12,
//                     padding: '4px 8px',
//                   }}
//                 >
//                   <span><Text type="secondary">PDF 页数：</Text>{record.pageCount ?? '-'}</span>
//                   <span><Text type="secondary">解析字符数：</Text>{record.parsedChars ?? '-'}</span>
//                   <span><Text type="secondary">切片总字符数：</Text>{record.totalChars ?? '-'}</span>
//                   <span>
//                     <Text type="secondary">切分策略：</Text>
//                     {record.chunkConfig
//                       ? `${STRATEGY_LABEL[record.chunkConfig.strategy] ?? record.chunkConfig.strategy}` +
//                         ` · ${record.chunkConfig.chunkSize}/${record.chunkConfig.overlap}`
//                       : '默认（按字符）'}
//                   </span>
//                   {record.status === 'FAILED' && (
//                     <>
//                       <span><Text type="secondary">失败阶段：</Text>{record.errorStage || '-'}</span>
//                       <span><Text type="secondary">失败原因：</Text>{record.failedReason || '-'}</span>
//                     </>
//                   )}
//                   <span><Text type="secondary">docId：</Text>{record.docId}</span>
//                 </div>
//               ),
//             }}
//           />
//         </>
//       )}

//       {/* 检索配置编辑弹窗 */}
//       <Modal
//         title="编辑检索配置"
//         open={retrieveConfigOpen}
//         onCancel={() => setRetrieveConfigOpen(false)}
//         onOk={() => void saveRetrieveConfig()}
//         confirmLoading={retrieveSaving}
//         okText="保存配置"
//         cancelText="取消"
//         okButtonProps={{ 'aria-label': 'save-retrieve-config' }}
//         width={520}
//         footer={[
//           <Button
//             key="clear"
//             onClick={() => void clearRetrieveConfig()}
//             disabled={
//               kbInfo?.defaultTopK == null &&
//               kbInfo?.defaultScoreThreshold == null &&
//               kbInfo?.hybridAlpha == null
//             }
//           >
//             恢复全局默认
//           </Button>,
//           <Button key="cancel" onClick={() => setRetrieveConfigOpen(false)}>
//             取消
//           </Button>,
//           <Button
//             key="ok"
//             type="primary"
//             loading={retrieveSaving}
//             onClick={() => void saveRetrieveConfig()}
//           >
//             保存配置
//           </Button>,
//         ]}
//       >
//         <div style={{ marginTop: 20 }}>
//           <Text type="secondary" style={{ fontSize: 12 }}>
//             修改后立即生效，无需重新索引文档
//           </Text>
//           <div style={{ marginTop: 18 }}>
//             <RetrievalConfigPanel
//               value={retrieveDraft}
//               onChange={setRetrieveDraft}
//               globalDefaults={{ topK: 5, minScore: 0.35 }}
//             />
//           </div>
//           <div
//             style={{
//               marginTop: 20,
//               padding: 12,
//               background: token.colorFillQuaternary,
//               borderRadius: 8,
//             }}
//           >
//             <Text type="secondary" style={{ fontSize: 12 }}>
//               Agent 绑定时设置的检索参数会覆盖这里的值。将来如需恢复全局默认，可清空本库自定义配置。
//             </Text>
//           </div>
//         </div>
//       </Modal>

//       {/* 单文档重新解析：可顺带指定切分策略（文档级覆盖） */}
//       <Modal
//         title={reparseTarget?.status === 'READY' ? '重新解析（重建索引）' : '重新解析'}
//         open={reparseTarget !== null}
//         onCancel={() => setReparseTarget(null)}
//         onOk={() => {
//           const target = reparseTarget;
//           setReparseTarget(null);
//           if (target) void doReparse(target.docId, target.status === 'READY');
//         }}
//         okText="开始重新解析"
//         cancelText="取消"
//         okButtonProps={{ danger: reparseTarget?.status === 'READY' }}
//         width={560}
//       >
//         <div style={{ marginTop: 16 }}>
//           {reparseTarget?.status === 'READY' && (
//             <div
//               style={{
//                 marginBottom: 16,
//                 padding: 12,
//                 background: token.colorErrorBg,
//                 borderRadius: 8,
//               }}
//             >
//               <Text style={{ fontSize: 13, color: token.colorError }}>
//                 该文档当前处于「已就绪」状态。重建索引会先删除现有全部切片与向量再重新生成，
//                 手工编辑过的切片内容会丢失且无法恢复。
//               </Text>
//             </div>
//           )}
//           <Text type="secondary" style={{ fontSize: 12 }}>
//             切分策略：不选则沿用该文档原来的切法（文档快照），再退到库级默认。
//           </Text>
//           <div style={{ marginTop: 12 }}>
//             <ChunkConfigForm
//               value={reparseChunkConfig ?? { ...CHUNK_CONFIG_DEFAULTS, strategy: 'inherit' }}
//               onChange={setReparseChunkConfig}
//               allowInherit
//               inheritLabel="沿用原配置"
//             />
//           </div>
//           <div style={{ marginTop: 18 }}>
//             <Checkbox
//               checked={reparseParseConfig !== null}
//               onChange={(e) =>
//                 setReparseParseConfig(
//                   e.target.checked ? PARSE_CONFIG_DEFAULTS : null
//                 )
//               }
//             >
//               同时指定解析配置（不勾 = 沿用该文档原来的解析快照）
//             </Checkbox>
//             {reparseParseConfig && (
//               <div style={{ marginTop: 10 }}>
//                 <ParseConfigForm
//                   value={reparseParseConfig}
//                   onChange={setReparseParseConfig}
//                 />
//               </div>
//             )}
//           </div>
//         </div>
//       </Modal>

//       {/* 库级默认切片配置弹窗 */}
//       <Modal
//         title="编辑切片配置"
//         open={chunkConfigOpen}
//         onCancel={() => setChunkConfigOpen(false)}
//         onOk={() => void saveChunkConfig()}
//         confirmLoading={chunkConfigSaving}
//         okText="保存配置"
//         cancelText="取消"
//         width={560}
//         footer={[
//           <Button key="clear" onClick={() => void clearChunkConfig()} disabled={!kbInfo?.chunkConfig}>
//             恢复全局默认
//           </Button>,
//           <Button key="cancel" onClick={() => setChunkConfigOpen(false)}>
//             取消
//           </Button>,
//           <Button key="ok" type="primary" loading={chunkConfigSaving} onClick={() => void saveChunkConfig()}>
//             保存配置
//           </Button>,
//         ]}
//       >
//         <div style={{ marginTop: 20 }}>
//           <Text type="secondary" style={{ fontSize: 12 }}>
//             这里配的是新登记文档的默认切法。已登记的文档不会被静默改掉 ——
//             要换切法请在文档列表里重解析并显式指定策略。
//           </Text>
//           <div style={{ marginTop: 18 }}>
//             <ChunkConfigForm value={chunkConfigDraft} onChange={setChunkConfigDraft} />
//           </div>
//         </div>
//       </Modal>

//       {/* 库级解析配置弹窗 */}
//       <Modal
//         title="编辑解析配置"
//         open={parseConfigOpen}
//         onCancel={() => setParseConfigOpen(false)}
//         confirmLoading={parseConfigSaving}
//         okText="保存配置"
//         cancelText="取消"
//         width={560}
//         footer={[
//           <Button key="clear" onClick={() => void clearParseConfig()} disabled={!kbInfo?.parseConfig}>
//             恢复默认（全关）
//           </Button>,
//           <Button key="cancel" onClick={() => setParseConfigOpen(false)}>
//             取消
//           </Button>,
//           <Button
//             key="ok"
//             type="primary"
//             loading={parseConfigSaving}
//             onClick={() => void saveParseConfig()}
//           >
//             保存配置
//           </Button>,
//         ]}
//       >
//         <div style={{ marginTop: 20 }}>
//           <Text type="secondary" style={{ fontSize: 12 }}>
//             这里配的是新登记文档的默认解析行为。已登记的文档不会被静默改掉 ——
//             要让它们生效请在文档列表里重解析。
//           </Text>
//           <div style={{ marginTop: 18 }}>
//             <ParseConfigForm value={parseConfigDraft} onChange={setParseConfigDraft} />
//           </div>
//         </div>
//       </Modal>

//       {/* 批量重新解析的确认弹窗 */}
//       <Modal
//         title="确认批量重建索引？"
//         open={batchReparseOpen}
//         onCancel={() => setBatchReparseOpen(false)}
//         onOk={confirmBatchReparse}
//         okText="确认重建"
//         cancelText="取消"
//         okButtonProps={{ danger: true }}
//       >
//         <Text type="secondary" style={{ fontSize: 13 }}>
//           将对所选的 {selectedCount} 个文档重建索引。
//         </Text>
//         {selectedHasReady && (
//           <div
//             style={{
//               marginTop: 12,
//               padding: 12,
//               background: token.colorErrorBg,
//               borderRadius: 8,
//             }}
//           >
//             <Text style={{ fontSize: 13, color: token.colorError }}>
//               其中包含已就绪的文档：它们的现有切片与向量会被删除后重建，
//               手工编辑过的切片内容将丢失且无法恢复。
//             </Text>
//           </div>
//         )}
//         <div style={{ marginTop: 16 }}>
//           <Text strong style={{ fontSize: 13 }}>
//             切分策略（统一应用到所选文档）
//           </Text>
//           <div style={{ marginTop: 10 }}>
//             <ChunkConfigForm
//               value={batchChunkConfig ?? CHUNK_CONFIG_DEFAULTS}
//               onChange={(next) =>
//                 setBatchChunkConfig(next.strategy === 'inherit' ? null : next)
//               }
//               allowInherit
//               inheritLabel="沿用各文档现有策略"
//             />
//           </div>
//         </div>
//         <div style={{ marginTop: 16 }}>
//           <Checkbox
//             checked={batchParseConfig !== null}
//             onChange={(e) =>
//               setBatchParseConfig(e.target.checked ? PARSE_CONFIG_DEFAULTS : null)
//             }
//           >
//             同时指定解析配置（不勾 = 各文档沿用现有解析快照）
//           </Checkbox>
//           {batchParseConfig && (
//             <div style={{ marginTop: 10 }}>
//               <ParseConfigForm value={batchParseConfig} onChange={setBatchParseConfig} />
//             </div>
//           )}
//         </div>
//       </Modal>
//     </div>
//   );
// }

// export default KnowledgeDetailPage;

import { useState, useEffect, useCallback, useMemo, useRef } from 'react';
import {
  Typography, Button, Table, Tag, Space, Select, Progress, Tooltip,
  theme, Modal, Row, Col, Input, Checkbox,
} from 'antd';
import {
  ArrowLeftOutlined,
  ExperimentOutlined,
  ReloadOutlined,
  SearchOutlined,
  SettingOutlined,
  FileTextOutlined,
  CheckCircleOutlined,
  DatabaseOutlined,
} from '@ant-design/icons';
import { useParams, useNavigate, Link } from 'react-router-dom';
import type { ColumnsType } from 'antd/es/table';
import { http, ApiError } from '@/utils/request';
import { message } from '@/utils/message';
import {
  getDocumentImpact,
  batchDeleteDocuments,
  batchReparseDocuments,
  type DocumentImpact,
  chunkPreview,
  type ChunkPreviewVO,
} from '@/api/document';
import { reindexKb, type ReindexResultVO } from '@/api/knowledge';
import FileUploader from '@/components/FileUploader';
import ChunkConfigForm, {
  CHUNK_CONFIG_DEFAULTS,
  chunkConfigForRequest,
  type ChunkConfigValue,
} from '@/components/knowledge/ChunkConfigForm';
import ParseConfigForm, {
  PARSE_CONFIG_DEFAULTS,
  type ParseConfigValue,
} from '@/components/knowledge/ParseConfigForm';
import RetrievalConfigPanel, {
  type RetrievalConfigValue,
} from '@/components/knowledge/RetrievalConfigPanel';
import EmptyState from '@/components/status/EmptyState';
import LoadingState from '@/components/status/LoadingState';
import ErrorState from '@/components/status/ErrorState';
import KbIconView from '@/components/KbIconView';
import { ConfirmDelete } from '@/utils/confirm';

const { Title, Text } = Typography;

interface KbInfo {
  kbId: string;
  name: string;
  description: string | null;
  embeddingModelId: string | null;
  embeddingModel: string | null;
  embeddingDim: number | null;
  status: string;
  documentCount: number;
  defaultTopK?: number | null;
  defaultScoreThreshold?: number | null;
  /** 库级默认切片配置；null = 未设置，新登记文档走全局默认档 */
  chunkConfig?: ChunkConfigValue | null;
  /** 库级解析配置；null = 全关（与上线前一致） */
  parseConfig?: ParseConfigValue | null;
  /** 混合检索权重；null = 继承全局默认 0（纯向量） */
  hybridAlpha?: number | null;
  /** 当前生效的混合检索权重 */
  effectiveHybridAlpha?: number | null;
  iconType?: string | null;
  iconValue?: string | null;
  effectiveTopK?: number | null;
  effectiveMinScore?: number | null;
  createdAt: string;
  updatedAt?: string | null;
}

interface KbStats {
  totalDocs: number;
  readyDocs: number;
  failedDocs: number;
  processingDocs: number;
  totalChunks: number;
  enabledChunks: number;
  totalChunkChars: number;
  totalVectors: number;
  totalParsedChars: number;
}

interface EmbeddingModelInfo {
  id: string;
  name: string;
  modelName: string;
  embeddingDim?: number | null;
  status: string;
}

interface DocItem {
  docId: string;
  kbId: string;
  originalName: string;
  fileType: string;
  fileSize: number;
  status: 'UPLOADED' | 'PARSING' | 'CHUNKING' | 'EMBEDDING' | 'READY' | 'FAILED';
  indexStatus?: string;
  failedReason?: string | null;
  errorStage?: string | null;
  pageCount?: number | null;
  parsedChars?: number | null;
  totalChunks: number;
  totalChars?: number | null;
  /** 切片配置快照：这份文档当时是按什么切的 */
  chunkConfig?: ChunkConfigValue | null;
  createdAt: string;
  updatedAt?: string | null;
}

interface IndexStatus {
  docId: string;
  status: string;
  failedReason?: string | null;
  errorStage?: string | null;
  progress?: { stage: string; totalChunks: number; embeddedChunks: number };
}

const STATUS_FILTERS = [
  { value: 'ALL', label: '全部状态' },
  { value: 'READY', label: '已就绪' },
  { value: 'PROCESSING', label: '处理中' },
  { value: 'FAILED', label: '失败' },
];

const DOC_STATUS: Record<string, { label: string; color?: string }> = {
  UPLOADED: { label: '待解析', color: 'default' },
  PARSING: { label: '解析中', color: 'processing' },
  CHUNKING: { label: '切片中', color: 'processing' },
  EMBEDDING: { label: '向量化中', color: 'processing' },
  READY: { label: '已就绪', color: 'success' },
  FAILED: { label: '失败', color: 'error' },
};

const STRATEGY_LABEL: Record<string, string> = {
  default: '默认（按字符）',
  markdown: '结构感知',
  custom: '自定义',
};

/** 解析配置里已开启的项数（详情页概览用） */
function parseConfigEnabledCount(config?: ParseConfigValue | null): number {
  if (!config) return 0;
  return Object.values(config).filter(Boolean).length;
}

const PROCESSING_STATES = ['UPLOADED', 'PARSING', 'CHUNKING', 'EMBEDDING'];

/**
 * 可以重建索引的文档状态。
 *
 * - FAILED：本来就没有可用切片，重建不丢东西，直接做；
 * - READY：切片可能被人手工编辑过，重建会覆盖 → 前端弹二次确认，
 *   并带 confirmOverwrite=true（后端不确认就拒）。
 *
 * 四个中间态不行：Job 在途，手工插入会撞唯一索引。
 */
const REPARSEABLE_STATES = ['FAILED', 'READY'];

/** 文档列表默认每页条数（服务端分页，上限 100） */
const DEFAULT_DOC_PAGE_SIZE = 10;

/** 搜索词防抖：每敲一个字都打一次后端会把库拖垮 */
const KEYWORD_DEBOUNCE_MS = 350;

function formatSize(bytes: number) {
  if (!bytes) return '0 B';
  const k = 1024;
  const sizes = ['B', 'KB', 'MB', 'GB'];
  const i = Math.floor(Math.log(bytes) / Math.log(k));
  return `${parseFloat((bytes / Math.pow(k, i)).toFixed(2))} ${sizes[i]}`;
}

function formatDate(iso?: string | null) {
  if (!iso) return '-';
  return iso.replace('T', ' ').slice(0, 16);
}

function KnowledgeDetailPage() {
  const { id } = useParams();
  const navigate = useNavigate();
  const { token } = theme.useToken();

  const [data, setData] = useState<DocItem[]>([]);
  const [total, setTotal] = useState(0);
  const [loading, setLoading] = useState(true);
  const [loadFailed, setLoadFailed] = useState(false);
  const [kbUnavailable, setKbUnavailable] = useState(false);
  const [kbInfo, setKbInfo] = useState<KbInfo | null>(null);
  const [kbStats, setKbStats] = useState<KbStats | null>(null);
  const [modelInfo, setModelInfo] = useState<EmbeddingModelInfo | null>(null);
  const [statusFilter, setStatusFilter] = useState('ALL');
  const [keyword, setKeyword] = useState('');
  /** 真正发给后端的关键词（防抖后的值） */
  const [keywordQuery, setKeywordQuery] = useState('');
  /** 文档列表服务端分页：页码与页大小都受控，不再一次拉全量再本地分页 */
  const [docPage, setDocPage] = useState(1);
  const [docPageSize, setDocPageSize] = useState(DEFAULT_DOC_PAGE_SIZE);
  const [retrieveConfigOpen, setRetrieveConfigOpen] = useState(false);
  /**
   * 库级检索参数草稿：null = 继承全局默认。
   *
   * ⚠️ 用**库级值**（defaultTopK）填草稿，不能用生效值（effectiveTopK）——
   * 生效值是「库级 ?? 全局」算出来的，拿它回填再保存，就把「继承」
   * 默默变成了「写死一个具体值」，以后改全局默认它不跟了。
   */
  const [retrieveDraft, setRetrieveDraft] = useState<RetrievalConfigValue>({
    topK: null,
    scoreThreshold: null,
    hybridAlpha: null,
  });
  const [retrieveSaving, setRetrieveSaving] = useState(false);

  /** 库级解析配置的编辑弹窗 */
  const [parseConfigOpen, setParseConfigOpen] = useState(false);
  const [parseConfigDraft, setParseConfigDraft] = useState<ParseConfigValue>(PARSE_CONFIG_DEFAULTS);
  const [parseConfigSaving, setParseConfigSaving] = useState(false);
  /** 库级默认切片配置的编辑弹窗 */
  const [chunkConfigOpen, setChunkConfigOpen] = useState(false);
  const [chunkConfigDraft, setChunkConfigDraft] = useState<ChunkConfigValue>(CHUNK_CONFIG_DEFAULTS);
  const [chunkConfigSaving, setChunkConfigSaving] = useState(false);
  const [progressMap, setProgressMap] = useState<Record<string, IndexStatus>>({});
  const [expandedRowKeys, setExpandedRowKeys] = useState<React.Key[]>([]);
  const [selectedDocIds, setSelectedDocIds] = useState<React.Key[]>([]);

  // 切分预览
  const [previewTarget, setPreviewTarget] = useState<DocItem | null>(null);
  const [previewChunkConfig, setPreviewChunkConfig] = useState<ChunkConfigValue>({
    ...CHUNK_CONFIG_DEFAULTS, strategy: 'inherit',
  });
  const [previewParseConfig, setPreviewParseConfig] = useState<ParseConfigValue | null>(null);
  const [previewResult, setPreviewResult] = useState<ChunkPreviewVO | null>(null);
  const [previewLoading, setPreviewLoading] = useState(false);

  // 库级重建索引
  const [reindexMode, setReindexMode] = useState<'vector' | 'rechunk' | null>(null);
  const [reindexForce, setReindexForce] = useState(false);
  const [reindexForceConfirmed, setReindexForceConfirmed] = useState(false);
  const [reindexChunkConfig, setReindexChunkConfig] = useState<ChunkConfigValue>(CHUNK_CONFIG_DEFAULTS);
  const [reindexConfirmOverwrite, setReindexConfirmOverwrite] = useState(false);
  const [reindexLoading, setReindexLoading] = useState(false);
  const [reindexResult, setReindexResult] = useState<ReindexResultVO | null>(null);
  const [reindexTimedOut, setReindexTimedOut] = useState(false);
  const reindexRequestFinishedRef = useRef(false);


  const fetchData = useCallback(async () => {
    if (!id) return;
    try {
      setLoading(true);
      setLoadFailed(false);
      const [infoRes, docRes] = await Promise.all([
        http.get<KbInfo>(`/knowledge-bases/${id}`),
        http.get<{ list: DocItem[]; total: number }>(
          `/knowledge-bases/${id}/documents`,
          {
            // 真分页：页码、页大小、状态筛选、关键词全部下推服务端。
            // 原来「一次拉 100 条再本地过滤+分页」有两个错：
            //   1. 超过 100 篇的库，第 101 篇起根本看不到；
            //   2. 状态/关键词筛选在前端做，只过滤当前页，
            //      筛选结果的条数与页码都是假的。
            params: {
              page: docPage,
              pageSize: docPageSize,
              status: statusFilter === 'ALL' ? undefined : statusFilter,
              keyword: keywordQuery || undefined,
            },
          }
        ),
      ]);

      setKbInfo(infoRes);
      setData(docRes?.list || []);
      setTotal(docRes?.total || 0);

      try {
        const statsRes = await http.get<KbStats>(`/knowledge-bases/${id}/stats`);
        setKbStats(statsRes);
      } catch (e) {
        console.error('查询知识库统计失败', e);
        setKbStats(null);
      }

      if (infoRes?.embeddingModelId) {
        try {
          const m = await http.get<EmbeddingModelInfo>(
            `/models/${infoRes.embeddingModelId}`
          );
          setModelInfo(m);
        } catch (e) {
          console.error('查询向量模型配置失败', e);
          setModelInfo(null);
        }
      } else {
        setModelInfo(null);
      }
    } catch (error) {
      if (error instanceof ApiError && error.code === 44001) {
        console.warn('知识库不可读（已停用或已删除）', error.message);
        setKbUnavailable(true);
      } else {
        console.error('获取知识库详情失败', error);
        setLoadFailed(true);
      }
    } finally {
      setLoading(false);
    }
  }, [id, docPage, docPageSize, statusFilter, keywordQuery]);

  useEffect(() => {
    void fetchData();
  }, [fetchData]);

  // 搜索词防抖：停手 350ms 才发请求
  useEffect(() => {
    const timer = window.setTimeout(() => setKeywordQuery(keyword.trim()), KEYWORD_DEBOUNCE_MS);
    return () => window.clearTimeout(timer);
  }, [keyword]);

  // 筛选条件变了就回到第一页：停在第 5 页看筛选结果会直接是空页
  useEffect(() => {
    setDocPage(1);
  }, [statusFilter, keywordQuery, docPageSize]);

  const processingIds = useMemo(
    () => data.filter((d) => PROCESSING_STATES.includes(d.status)).map((d) => d.docId),
    [data]
  );
  const processingKey = processingIds.join(',');

  useEffect(() => {
    if (!processingKey) return;
    const ids = processingKey.split(',');
    let cancelled = false;

    const tick = async () => {
      const results = await Promise.all(
        ids.map((docId) =>
          http.get<IndexStatus>(`/documents/${docId}/index-status`).catch(() => null)
        )
      );
      if (cancelled) return;

      const patch: Record<string, IndexStatus> = {};
      results.forEach((r, i) => {
        if (r) patch[ids[i]] = r;
      });
      setProgressMap((prev) => ({ ...prev, ...patch }));

      const allDone = results.every(
        (r) => r && (r.status === 'READY' || r.status === 'FAILED')
      );
      if (allDone) void fetchData();
    };

    void tick();
    const timer = window.setInterval(() => void tick(), 3000);
    return () => {
      cancelled = true;
      window.clearInterval(timer);
    };
  }, [processingKey, fetchData]);

  const readyCount = kbStats?.readyDocs ?? data.filter((d) => d.status === 'READY').length;
  const failedCount = kbStats?.failedDocs ?? data.filter((d) => d.status === 'FAILED').length;
  const processingCount =
    kbStats?.processingDocs ?? data.filter((d) => PROCESSING_STATES.includes(d.status)).length;
  // 全库口径优先用 stats 端点；拿不到时只有在「无筛选」下才能用列表总数充当
  const totalDocs = kbStats?.totalDocs ?? (statusFilter === 'ALL' ? total : null);
  const hasFailed = failedCount > 0;

  // 筛选与搜索已下推服务端（fetchData 里带 status/keyword），本地不再过滤：
  // 本地过滤只能过滤当前页，条数与页数都会失真

  const handleDelete = useCallback(async (docId: string) => {
    let content = '删除后，该文档及所有相关的切片将被永久移除，确定要继续吗？';
    try {
      const impact: DocumentImpact = await getDocumentImpact(docId);
      const parts: string[] = [];
      if (impact.chunkCount > 0) {
        parts.push(`${impact.chunkCount} 个切片与 ${impact.vectorCount} 个向量`);
      }
      let text = `将删除文档《${impact.documentName}》`;
      if (parts.length > 0) text += `，同时移除 ${parts.join('、')}`;
      if (impact.boundAgentCount > 0) {
        text += `。该知识库已被 ${impact.boundAgentCount} 个 Agent 绑定，删除后这些 Agent 将不再召回此库内容`;
      }
      content = `${text}。确定要继续吗？`;
    } catch (e) {
      console.error('查询删除影响失败，使用默认提示', e);
    }

    ConfirmDelete(
      async () => {
        try {
          await http.delete(`/documents/${docId}`);
          message.success('删除成功');
          setSelectedDocIds((prev) => prev.filter((k) => k !== docId));
          void fetchData();
        } catch (error) {
          console.error('删除文档失败', error);
        }
      },
      '确认删除该文档？',
      content
    );
  }, [fetchData]);

  const selectedReparsableCount = useMemo(
    () => data.filter(
      (d) => selectedDocIds.includes(d.docId) && REPARSEABLE_STATES.includes(d.status)
    ).length,
    [data, selectedDocIds]
  );

  const selectedCount = selectedDocIds.length;
  /**
   * 只有全部选中项都能重建才能批量重解析；否则会有一堆 44002 的无效请求。
   * 「解析中」的文档不能重建（Job 在途），所以它们不在 REPARSEABLE_STATES 里。
   */
  const canBatchReparse =
    selectedCount > 0 && selectedReparsableCount === selectedCount;
  /** 选中的文档里有没有就绪态（有就意味着要覆盖手工编辑，必须确认） */
  const selectedHasReady = useMemo(
    () => data.some((d) => selectedDocIds.includes(d.docId) && d.status === 'READY'),
    [data, selectedDocIds]
  );

  const handleBatchDelete = useCallback(() => {
    if (selectedCount === 0) return;
    ConfirmDelete(
      async () => {
        try {
          const res = await batchDeleteDocuments(id as string, selectedDocIds.map(String));
          if (res.failed > 0) {
            message.warning(`批量删除完成：${res.succeeded} 成功，${res.failed} 失败`);
          } else {
            message.success('批量删除成功');
          }
          setSelectedDocIds([]);
          void fetchData();
        } catch (error) {
          console.error('批量删除失败', error);
        }
      },
      `确认删除 ${selectedCount} 个文档？`,
      `将删除所选的 ${selectedCount} 个文档，以及它们的切片与向量。确定要继续吗？`
    );
  }, [id, selectedCount, selectedDocIds, fetchData]);

  /** 批量重建时的统一切分策略：null = 不指定（各自沿用自己的快照） */
  const [batchChunkConfig, setBatchChunkConfig] = useState<ChunkConfigValue | null>(null);
  /** 批量重解析的解析配置覆盖：null = 各文档沿用原快照 */
  const [batchParseConfig, setBatchParseConfig] = useState<ParseConfigValue | null>(null);

  const handleBatchReparse = useCallback(async () => {
    if (selectedCount === 0) return;
    try {
      // 只在选中了就绪态文档时声明「确认覆盖」：
      // 用户已经在批量确认弹窗里看到并接受了覆盖后果
      const draft = batchChunkConfig;
      const payload = draft ? chunkConfigForRequest(draft) : null;
      const res = await batchReparseDocuments(
        id as string,
        selectedDocIds.map(String),
        selectedHasReady,
        payload,
        batchParseConfig
      );
      if (res.failed > 0) {
        const firstError = res.items?.find((it) => !it.success)?.message;
        message.warning(
          `批量重解析完成：${res.succeeded} 成功，${res.failed} 失败${firstError ? `（${firstError}）` : ''}`
        );
      } else {
        message.success('批量重解析成功');
      }
      setSelectedDocIds([]);
      void fetchData();
    } catch (error) {
      console.error('批量重解析失败', error);
    }
  }, [id, selectedCount, selectedDocIds, selectedHasReady, batchChunkConfig, batchParseConfig, fetchData]);

  /** 批量重解析的确认弹窗：选中有就绪态时必须告知会覆盖手工编辑 */
  const [batchReparseOpen, setBatchReparseOpen] = useState(false);
  const confirmBatchReparse = useCallback(() => {
    setBatchReparseOpen(false);
    void handleBatchReparse();
  }, [handleBatchReparse]);

  const openRetrieveConfig = useCallback(() => {
    if (!kbInfo) return;
    setRetrieveDraft({
      topK: kbInfo.defaultTopK ?? null,
      scoreThreshold: kbInfo.defaultScoreThreshold ?? null,
      hybridAlpha: kbInfo.hybridAlpha ?? null,
    });
    setRetrieveConfigOpen(true);
  }, [kbInfo]);

  const saveRetrieveConfig = useCallback(async () => {
    if (!kbInfo) return;
    try {
      setRetrieveSaving(true);
      // 全量覆盖语义：三项一起发，null 就是「清空 → 继承全局」
      const body: Record<string, unknown> = {
        topK: retrieveDraft.topK,
        scoreThreshold: retrieveDraft.scoreThreshold,
        hybridAlpha: retrieveDraft.hybridAlpha,
      };
      await http.put(`/knowledge-bases/${kbInfo.kbId}/retrieve-config`, body);
      message.success('检索配置已保存');
      setRetrieveConfigOpen(false);
      void fetchData();
    } catch (error) {
      console.error('保存检索配置失败', error);
    } finally {
      setRetrieveSaving(false);
    }
  }, [kbInfo, retrieveDraft, fetchData]);

  /**
   * 清空库级检索配置：恢复继承全局默认。
   *
   * ⚠️ 该端点是全量覆盖语义（传 null = 清空），所以要把三项一起传 null，
   * 漏传某项等于把那一项也清掉。
   */
  const clearRetrieveConfig = useCallback(async () => {
    if (!kbInfo) return;
    try {
      setRetrieveSaving(true);
      await http.put(`/knowledge-bases/${kbInfo.kbId}/retrieve-config`, {
        topK: null,
        scoreThreshold: null,
        hybridAlpha: null,
      });
      message.success('已恢复全局默认');
      setRetrieveConfigOpen(false);
      void fetchData();
    } catch (error) {
      console.error('清空检索配置失败', error);
    } finally {
      setRetrieveSaving(false);
    }
  }, [kbInfo, fetchData]);

  /**
   * 打开库级切片配置弹窗：预填当前库级配置（没配过就展示全局默认档）。
   */
  const openChunkConfig = useCallback(() => {
    if (!kbInfo) return;
    const current = kbInfo.chunkConfig;
    setChunkConfigDraft(
      current
        ? {
            strategy: current.strategy,
            chunkSize: current.chunkSize ?? 500,
            overlap: current.overlap ?? 50,
            boundary: current.boundary ?? 'char',
          }
        : CHUNK_CONFIG_DEFAULTS
    );
    setChunkConfigOpen(true);
  }, [kbInfo]);

  /**
   * 保存库级默认切片配置。
   *
   * 只影响**新登记**的文档；存量文档要换策略得显式重新解析
   * （后端会把实际生效的配置存成文档快照）。
   */
  const saveChunkConfig = useCallback(async () => {
    if (!kbInfo) return;
    try {
      setChunkConfigSaving(true);
      const draft = chunkConfigDraft;
      await http.put(`/knowledge-bases/${kbInfo.kbId}/chunk-config`, {
        ...chunkConfigForRequest(draft),
      });
      message.success('切片配置已保存');
      setChunkConfigOpen(false);
      void fetchData();
    } catch (error) {
      console.error('保存切片配置失败', error);
    } finally {
      setChunkConfigSaving(false);
    }
  }, [kbInfo, chunkConfigDraft, fetchData]);

  /** 清空库级默认：恢复「新登记文档走全局默认档」 */
  const clearChunkConfig = useCallback(async () => {    if (!kbInfo) return;
    try {
      setChunkConfigSaving(true);
      await http.put(`/knowledge-bases/${kbInfo.kbId}/chunk-config`, {});
      message.success('已恢复全局默认');
      setChunkConfigOpen(false);
      void fetchData();
    } catch (error) {
      console.error('清空切片配置失败', error);
    } finally {
      setChunkConfigSaving(false);
    }
  }, [kbInfo, fetchData]);

  /**
   * 打开库级解析配置弹窗：预填当前库级配置（没配过 = 全关）。
   */
  const openParseConfig = useCallback(() => {
    if (!kbInfo) return;
    setParseConfigDraft(kbInfo.parseConfig ?? PARSE_CONFIG_DEFAULTS);
    setParseConfigOpen(true);
  }, [kbInfo]);

  /**
   * 保存库级解析配置。
   *
   * 只影响**新登记**的文档；存量文档要生效得显式重新解析
   * （后端会把实际生效的配置存成文档快照）。
   */
  const saveParseConfig = useCallback(async () => {
    if (!kbInfo) return;
    try {
      setParseConfigSaving(true);
      await http.put(`/knowledge-bases/${kbInfo.kbId}/parse-config`, parseConfigDraft);
      message.success('解析配置已保存');
      setParseConfigOpen(false);
      void fetchData();
    } catch (error) {
      console.error('保存解析配置失败', error);
    } finally {
      setParseConfigSaving(false);
    }
  }, [kbInfo, parseConfigDraft, fetchData]);

  /** 清空库级解析配置：恢复「全关」（与上线前一致） */
  const clearParseConfig = useCallback(async () => {
    if (!kbInfo) return;
    try {
      setParseConfigSaving(true);
      await http.put(`/knowledge-bases/${kbInfo.kbId}/parse-config`, {});
      message.success('已恢复默认（全关）');
      setParseConfigOpen(false);
      void fetchData();
    } catch (error) {
      console.error('清空解析配置失败', error);
    } finally {
      setParseConfigSaving(false);
    }
  }, [kbInfo, fetchData]);

  /**
   * 2.16 重新解析：失败态直接重建；就绪态会覆盖手工编辑过的切片，必须二次确认。
   *
   * 后端契约：READY 文档必须带 confirmOverwrite=true，否则返回 44002。
   */
  const [reparseTarget, setReparseTarget] = useState<{ docId: string; status: string } | null>(
    null
  );
  /** 重解析时的切片策略覆盖：null = 不指定（沿用文档快照 → 库级默认） */
  const [reparseChunkConfig, setReparseChunkConfig] = useState<ChunkConfigValue | null>(null);
  /** 重解析时的解析配置覆盖：null = 不指定（沿用文档快照 → 库级默认） */
  const [reparseParseConfig, setReparseParseConfig] = useState<ParseConfigValue | null>(null);

  const doReparse = useCallback(async (docId: string, overwrite: boolean) => {
    try {
      const body: Record<string, unknown> = {};
      if (overwrite) {
        body.confirmOverwrite = true;
      }
      const draft = reparseChunkConfig;
      const chunkPayload = draft ? chunkConfigForRequest(draft) : null;
      if (chunkPayload) {
        body.chunkConfig = chunkPayload;
      }
      const parseDraft = reparseParseConfig;
      if (parseDraft) {
        body.parseConfig = parseDraft;
      }
      await http.post(`/documents/${docId}/reparse`, body);
      message.success('已提交重新解析');
      void fetchData();
    } catch (error) {
      console.error('重新解析失败', error);
    }
  }, [fetchData, reparseChunkConfig, reparseParseConfig]);

  const handleReparse = useCallback((docId: string, status: string) => {
    // 统一走弹窗：弹窗里可以顺带改切分策略（文档级覆盖）
    setReparseTarget({ docId, status });
    setReparseChunkConfig(null);
  }, []);

  const openChunkPreview = useCallback((record: DocItem) => {
    setPreviewTarget(record);
    setPreviewChunkConfig({ ...CHUNK_CONFIG_DEFAULTS, strategy: 'inherit' });
    setPreviewParseConfig(null);
    setPreviewResult(null);
  }, []);

  const runChunkPreview = useCallback(async () => {
    if (!id || !previewTarget) return;
    try {
      setPreviewLoading(true);
      const chunkConfig = chunkConfigForRequest(previewChunkConfig);
      const result = await chunkPreview(id, previewTarget.docId, {
        chunkConfig,
        parseConfig: previewParseConfig,
        limit: 200,
      });
      setPreviewResult(result);
    } catch (error) {
      if (error instanceof ApiError && error.code === 44017) {
        message.warning('文件超过 20MB，暂不支持在线预览，请下载原文件查看');
      } else {
        console.error('切分预览失败', error);
      }
    } finally {
      setPreviewLoading(false);
    }
  }, [id, previewTarget, previewChunkConfig, previewParseConfig]);

  const pollReindexDocumentStates = useCallback(async () => {
    if (!id) return false;
    const deadline = Date.now() + 5 * 60 * 1000;
    while (Date.now() < deadline) {
      try {
        const res = await http.get<{ list: DocItem[] }>(`/knowledge-bases/${id}/documents`, {
          params: { page: 1, pageSize: 100 },
        });
        const docs = res?.list ?? [];
        const stillProcessing = docs.some((doc) => PROCESSING_STATES.includes(doc.status));
        // 同步重建请求尚未返回前，即使第一次查询还没观察到 PROCESSING，也不能提前结束轮询。
        if (reindexRequestFinishedRef.current && !stillProcessing) return true;
      } catch (error) {
        console.warn('重建索引状态轮询失败', error);
      }
      await new Promise((resolve) => window.setTimeout(resolve, 3000));
    }
    return false;
  }, [id]);

  const submitReindex = useCallback(async () => {
    if (!id || !reindexMode) return;
    try {
      setReindexLoading(true);
      setReindexTimedOut(false);
      setReindexResult(null);
      const isRechunk = reindexMode === 'rechunk';
      const chunkConfig = isRechunk ? chunkConfigForRequest(reindexChunkConfig) : null;
      const requestBody = isRechunk
        ? { chunkConfig, confirmOverwrite: reindexConfirmOverwrite }
        : { force: reindexForce };
      reindexRequestFinishedRef.current = false;
      const requestPromise = reindexKb(id, requestBody).finally(() => {
        reindexRequestFinishedRef.current = true;
      });
      const [result] = await Promise.all([
        requestPromise,
        pollReindexDocumentStates().then((completed) => {
          if (!completed) setReindexTimedOut(true);
        }),
      ]);
      setReindexResult(result);
      message.success('重建索引请求已完成');
      void fetchData();
    } catch (error) {
      console.error('重建索引失败', error);
    } finally {
      setReindexLoading(false);
    }
  }, [id, reindexMode, reindexChunkConfig, reindexConfirmOverwrite, reindexForce, pollReindexDocumentStates, fetchData]);

  const columns: ColumnsType<DocItem> = useMemo(() => {
    const cols: ColumnsType<DocItem> = [
      {
        title: '文档名称',
        dataIndex: 'originalName',
        key: 'originalName',
        ellipsis: true,
        render: (name: string, record) => (
          <Link
            className="kb-document-link"
            to={`/app/knowledge/documents/${record.docId}/chunks?kbId=${id}`}
            title={name}
          >
            <FileTextOutlined />
            <span>{name}</span>
          </Link>
        ),
      },
      {
        title: '格式',
        dataIndex: 'fileType',
        key: 'fileType',
        width: 82,
        render: (type: string) => (
          <Tag bordered={false} color="blue">
            {type ? type.toUpperCase() : '未知'}
          </Tag>
        ),
      },
      {
        title: '大小',
        dataIndex: 'fileSize',
        key: 'fileSize',
        width: 100,
        render: formatSize,
      },
      {
        title: '解析状态',
        dataIndex: 'status',
        key: 'status',
        width: 145,
        render: (_: unknown, record) => {
          const st = DOC_STATUS[record.status] || { label: record.status };
          const prog = progressMap[record.docId]?.progress;

          if (record.status === 'EMBEDDING') {
            const done = prog?.embeddedChunks ?? 0;
            const all = prog?.totalChunks ?? 0;
            const pct = all > 0 ? Math.round((done / all) * 100) : 0;
            return (
              <div style={{ minWidth: 100 }}>
                <Tag color={st.color} bordered={false}>{st.label}</Tag>
                <Progress
                  percent={pct}
                  size="small"
                  showInfo={false}
                  strokeColor={token.colorPrimary}
                  style={{ margin: '2px 0' }}
                />
                <Text type="secondary" style={{ fontSize: 11 }}>
                  {done}/{all || '?'} 切片
                </Text>
              </div>
            );
          }
          return <Tag color={st.color} bordered={false}>{st.label}</Tag>;
        },
      },
      {
        title: '切片数',
        dataIndex: 'totalChunks',
        key: 'totalChunks',
        width: 82,
        render: (n: number) => (
          <span style={{ fontVariantNumeric: 'tabular-nums' }}>{n ?? 0}</span>
        ),
      },
    ];

    if (hasFailed) {
      cols.push({
        title: '失败原因',
        dataIndex: 'failedReason',
        key: 'failedReason',
        width: 190,
        ellipsis: true,
        render: (reason: string | null, record) =>
          record.status === 'FAILED' ? (
            <Tooltip title={`${record.errorStage || ''} ${reason || ''}`.trim()}>
              <Text type="danger">{reason || record.errorStage || '未知'}</Text>
            </Tooltip>
          ) : '-',
      });
    }

    cols.push(
      {
        title: '上传时间',
        dataIndex: 'createdAt',
        key: 'createdAt',
        width: 145,
        render: formatDate,
      },
      {
        title: '最后处理',
        dataIndex: 'updatedAt',
        key: 'updatedAt',
        width: 145,
        render: (iso?: string | null) => formatDate(iso),
      },
      {
        title: '操作',
        key: 'action',
        width: 190,
        fixed: 'right',
        render: (_, record) => (
          <Space size={2}>
            <Button type="link" size="small" onClick={() => openChunkPreview(record)}>
              切分预览
            </Button>
            <Button
              type="link"
              size="small"
              onClick={() => navigate(
                `/app/knowledge/documents/${record.docId}/chunks?kbId=${id}`
              )}
            >
              切片
            </Button>
            {REPARSEABLE_STATES.includes(record.status) && (
              <Button
                type="link"
                size="small"
                onClick={() => handleReparse(record.docId, record.status)}
              >
                重解析
              </Button>
            )}
            <Button
              type="link"
              size="small"
              danger
              onClick={() => handleDelete(record.docId)}
            >
              删除
            </Button>
          </Space>
        ),
      }
    );

    return cols;
  }, [
    hasFailed, progressMap, token.colorPrimary, navigate, id,
    handleDelete, handleReparse, openChunkPreview,
  ]);

  const modelDisabled =
    modelInfo?.status !== undefined && modelInfo.status !== 'active';
  const modelLabel = modelInfo ? modelInfo.name : kbInfo?.embeddingModel || '未记录';
  const kbDim = kbInfo?.embeddingDim ?? null;
  const modelDim = modelInfo?.embeddingDim ?? null;

  const modelHint = modelInfo
    ? `${modelInfo.modelName}` +
      (kbDim ? ` · 本库 ${kbDim} 维` : modelDim ? ` · ${modelDim} 维` : '') +
      (kbDim && modelDim && kbDim !== modelDim
        ? `（模型默认 ${modelDim} 维）`
        : '')
    : kbDim
      ? `${kbDim} 维（快照，未核验）`
      : undefined;

  const stats = [
    {
      label: '文档总数',
      value: totalDocs === null ? '-' : String(totalDocs),
      hint:
        totalDocs === null
          ? '筛选中，总数以库统计为准'
          : processingCount > 0
            ? `${processingCount} 个处理中`
            : '知识库内全部文档',
      icon: <FileTextOutlined />,
      color: token.colorPrimary,
    },
    {
      label: '已就绪',
      value: `${readyCount}/${totalDocs ?? '-'}`,
      hint: failedCount > 0 ? `${failedCount} 个失败` : '仅统计 READY 状态',
      icon: <CheckCircleOutlined />,
      color: failedCount > 0 ? token.colorError : token.colorSuccess,
    },
    {
      label: '切片 / 向量',
      value: `${kbStats?.totalChunks ?? 0} / ${kbStats?.totalVectors ?? 0}`,
      hint: kbStats
        ? `${kbStats.enabledChunks} 个启用 · ${kbStats.totalChunkChars} 字符`
        : '暂无统计数据',
      icon: <DatabaseOutlined />,
      color: token.colorInfo,
    },
    {
      label: '向量模型',
      value: modelLabel,
      hint: modelDisabled ? '模型已停用，检索不可用' : modelHint || '模型信息',
      icon: <ExperimentOutlined />,
      color: modelDisabled ? token.colorError : token.colorPrimary,
      danger: modelDisabled,
    },
  ];

  const cardStyle: React.CSSProperties = {
    border: `1px solid ${token.colorBorderSecondary}`,
    borderRadius: 12,
    background: token.colorBgContainer,
  };

  return (
    <div className="knowledge-detail-page" style={{ color: token.colorText }}>
      <style>{`
        .knowledge-detail-page .kb-document-link {
          display: inline-flex;
          align-items: center;
          gap: 9px;
          min-width: 0;
          color: ${token.colorText};
          font-weight: 500;
          text-decoration: none;
        }
        .knowledge-detail-page .kb-document-link:hover {
          color: ${token.colorPrimary};
        }
        .knowledge-detail-page .kb-document-link span {
          overflow: hidden;
          text-overflow: ellipsis;
          white-space: nowrap;
        }
        .knowledge-detail-page .ant-table-wrapper {
          border: 1px solid ${token.colorBorderSecondary};
          border-radius: 10px;
          overflow: hidden;
        }
        .knowledge-detail-page .ant-table-thead > tr > th {
          font-size: 12px;
          font-weight: 600;
          color: ${token.colorTextSecondary};
          background: ${token.colorFillQuaternary};
        }
        .knowledge-detail-page .ant-table-tbody > tr > td {
          padding-top: 13px;
          padding-bottom: 13px;
        }
        .knowledge-detail-page .ant-table-tbody > tr:hover > td {
          background: ${token.colorPrimaryBg} !important;
        }
        .knowledge-detail-page .kb-stat-card {
          transition: border-color .2s ease, transform .2s ease;
        }
        .knowledge-detail-page .kb-stat-card:hover {
          border-color: ${token.colorPrimaryBorder};
          transform: translateY(-2px);
        }
        .knowledge-detail-page .kb-section-title {
          font-size: 15px;
          font-weight: 600;
          color: ${token.colorText};
        }
        @media (max-width: 768px) {
          .knowledge-detail-page .kb-header-actions {
            width: 100%;
          }
          .knowledge-detail-page .kb-header-actions > * {
            flex: 1;
          }
        }
      `}</style>

      {/* 页面头部 */}
      <div
        style={{
          display: 'flex',
          alignItems: 'center',
          gap: 12,
          marginBottom: 8,
          flexWrap: 'wrap',
        }}
      >
        <Button
          type="text"
          icon={<ArrowLeftOutlined />}
          onClick={() => navigate('/app/knowledge')}
          aria-label="返回知识库列表"
          style={{ color: token.colorTextSecondary }}
        />

        {kbInfo && (
          <KbIconView
            iconType={kbInfo.iconType}
            iconValue={kbInfo.iconValue}
            size={38}
            muted={kbInfo.status !== 'ACTIVE'}
          />
        )}

        <div style={{ flex: 1, minWidth: 180 }}>
          <div style={{ display: 'flex', alignItems: 'center', gap: 10, flexWrap: 'wrap' }}>
            <Title level={3} style={{ margin: 0, fontSize: 22 }}>
              {kbInfo?.name || '知识库详情'}
            </Title>
            {kbInfo?.status && (
              <Tag
                color={kbInfo.status === 'ACTIVE' ? 'success' : 'default'}
                bordered={false}
              >
                {kbInfo.status === 'ACTIVE' ? '运行中' : '已停用'}
              </Tag>
            )}
          </div>
          <Text type="secondary" style={{ fontSize: 13 }}>
            {kbInfo?.description || '暂无知识库描述'}
          </Text>
        </div>
      </div>

      {loading && !kbInfo ? (
        <LoadingState mode="page" />
      ) : kbUnavailable ? (
        <EmptyState
          type="custom"
          title="该知识库已停用"
          description="停用后该库不再参与检索召回，但文档与切片仍完整保留。可回到列表页重新启用。"
          action={
            <Button type="primary" onClick={() => navigate('/app/knowledge')}>
              返回知识库列表
            </Button>
          }
        />
      ) : loadFailed ? (
        <ErrorState type="network" onRetry={() => void fetchData()} />
      ) : (
        <>
          {/* 统计概览 */}
          <div style={{ marginTop: 22, marginBottom: 24 }}>
            <div style={{ marginBottom: 12 }}>
              <Text className="kb-section-title">知识库概览</Text>
              <Text type="secondary" style={{ marginLeft: 10, fontSize: 12 }}>
                当前知识库的运行与索引情况
              </Text>
            </div>

            <Row gutter={[12, 12]}>
              {stats.map((s) => (
                <Col xs={24} sm={12} xl={6} key={s.label}>
                  <div
                    className="kb-stat-card"
                    style={{
                      ...cardStyle,
                      padding: '17px 18px',
                      minHeight: 112,
                    }}
                  >
                    <div style={{ display: 'flex', alignItems: 'center', gap: 8 }}>
                      <span
                        style={{
                          color: s.color,
                          background: token.colorFillQuaternary,
                          borderRadius: 8,
                          width: 30,
                          height: 30,
                          display: 'inline-flex',
                          alignItems: 'center',
                          justifyContent: 'center',
                          fontSize: 15,
                        }}
                      >
                        {s.icon}
                      </span>
                      <Text type="secondary" style={{ fontSize: 13 }}>
                        {s.label}
                      </Text>
                    </div>
                    <div
                      style={{
                        marginTop: 10,
                        fontSize: 23,
                        fontWeight: 600,
                        lineHeight: 1.25,
                        color: s.danger ? token.colorError : token.colorText,
                        overflow: 'hidden',
                        textOverflow: 'ellipsis',
                        whiteSpace: 'nowrap',
                      }}
                      title={s.value}
                    >
                      {s.value}
                    </div>
                    <Text
                      type="secondary"
                      style={{
                        display: 'block',
                        fontSize: 11,
                        marginTop: 5,
                        color: s.danger ? token.colorError : undefined,
                      }}
                      ellipsis
                    >
                      {s.hint}
                    </Text>
                  </div>
                </Col>
              ))}
            </Row>
          </div>

          {/* 检索配置 */}
          <div
            style={{
              ...cardStyle,
              padding: '16px 18px',
              marginBottom: 24,
            }}
          >
            <div
              style={{
                display: 'flex',
                alignItems: 'center',
                justifyContent: 'space-between',
                gap: 16,
                flexWrap: 'wrap',
              }}
            >
              <div style={{ display: 'flex', alignItems: 'center', gap: 12 }}>
                <div
                  style={{
                    width: 36,
                    height: 36,
                    borderRadius: 9,
                    background: token.colorPrimaryBg,
                    color: token.colorPrimary,
                    display: 'flex',
                    alignItems: 'center',
                    justifyContent: 'center',
                  }}
                >
                  <SettingOutlined />
                </div>
                <div>
                  <div className="kb-section-title">检索配置</div>
                  <Text type="secondary" style={{ fontSize: 12 }}>
                    控制知识库检索时的召回数量与相似度要求
                  </Text>
                </div>
              </div>
              <Button onClick={openRetrieveConfig}>编辑配置</Button>
            </div>

            <Row gutter={[12, 10]} style={{ marginTop: 16 }}>
              <Col xs={12} sm={8}>
                <div style={{ background: token.colorFillQuaternary, borderRadius: 8, padding: '10px 12px' }}>
                  <Text type="secondary" style={{ fontSize: 12 }}>召回数量</Text>
                  <div style={{ fontSize: 17, fontWeight: 600, marginTop: 3 }}>
                    {kbInfo?.effectiveTopK ?? 5} 条
                  </div>
                </div>
              </Col>
              <Col xs={12} sm={8}>
                <div style={{ background: token.colorFillQuaternary, borderRadius: 8, padding: '10px 12px' }}>
                  <Text type="secondary" style={{ fontSize: 12 }}>相似度阈值</Text>
                  <div style={{ fontSize: 17, fontWeight: 600, marginTop: 3 }}>
                    {kbInfo?.effectiveMinScore ?? 0.35}
                  </div>
                </div>
              </Col>
              <Col xs={12} sm={8}>
                <div style={{ background: token.colorFillQuaternary, borderRadius: 8, padding: '10px 12px' }}>
                  <Text type="secondary" style={{ fontSize: 12 }}>混合检索 α</Text>
                  <div style={{ fontSize: 17, fontWeight: 600, marginTop: 3 }}>
                    {kbInfo?.effectiveHybridAlpha ?? 0}
                  </div>
                </div>
              </Col>
              <Col xs={24} sm={8}>
                <div style={{ background: token.colorFillQuaternary, borderRadius: 8, padding: '10px 12px' }}>
                  <Text type="secondary" style={{ fontSize: 12 }}>配置来源</Text>
                  <div style={{ marginTop: 5 }}>
                    <Tag
                      color={
                        kbInfo?.defaultTopK == null &&
                        kbInfo?.defaultScoreThreshold == null
                          ? 'default'
                          : 'blue'
                      }
                      bordered={false}
                    >
                      {kbInfo?.defaultTopK == null &&
                      kbInfo?.defaultScoreThreshold == null
                        ? '继承全局默认'
                        : '本库自定义'}
                    </Tag>
                  </div>
                </div>
              </Col>
            </Row>

            <Text type="secondary" style={{ display: 'block', marginTop: 12, fontSize: 11 }}>
              优先级：请求参数 &gt; Agent 绑定时的设置 &gt; 本库配置 &gt; 全局默认
            </Text>
          </div>

          {/* 切片配置（库级默认） */}
          <div
            style={{
              ...cardStyle,
              padding: '16px 18px',
              marginBottom: 24,
            }}
          >
            <div
              style={{
                display: 'flex',
                alignItems: 'center',
                justifyContent: 'space-between',
                gap: 16,
                flexWrap: 'wrap',
              }}
            >
              <div style={{ display: 'flex', alignItems: 'center', gap: 12 }}>
                <div
                  style={{
                    width: 36,
                    height: 36,
                    borderRadius: 9,
                    background: token.colorPrimaryBg,
                    color: token.colorPrimary,
                    display: 'flex',
                    alignItems: 'center',
                    justifyContent: 'center',
                  }}
                >
                  <DatabaseOutlined />
                </div>
                <div>
                  <div className="kb-section-title">切片配置</div>
                  <Text type="secondary" style={{ fontSize: 12 }}>
                    决定文档被切成什么样子：默认按字符切，结构感知档按标题与段落切
                  </Text>
                </div>
              </div>
              <Button onClick={openChunkConfig}>编辑配置</Button>
            </div>

            <Row gutter={[12, 10]} style={{ marginTop: 16 }}>
              <Col xs={12} sm={8}>
                <div style={{ background: token.colorFillQuaternary, borderRadius: 8, padding: '10px 12px' }}>
                  <Text type="secondary" style={{ fontSize: 12 }}>切分策略</Text>
                  <div style={{ fontSize: 17, fontWeight: 600, marginTop: 3 }}>
                    {STRATEGY_LABEL[kbInfo?.chunkConfig?.strategy ?? 'default']}
                  </div>
                </div>
              </Col>
              <Col xs={12} sm={8}>
                <div style={{ background: token.colorFillQuaternary, borderRadius: 8, padding: '10px 12px' }}>
                  <Text type="secondary" style={{ fontSize: 12 }}>切片长度 / 重叠</Text>
                  <div style={{ fontSize: 17, fontWeight: 600, marginTop: 3 }}>
                    {kbInfo?.chunkConfig?.chunkSize ?? 500} / {kbInfo?.chunkConfig?.overlap ?? 50}
                  </div>
                </div>
              </Col>
              <Col xs={24} sm={8}>
                <div style={{ background: token.colorFillQuaternary, borderRadius: 8, padding: '10px 12px' }}>
                  <Text type="secondary" style={{ fontSize: 12 }}>配置来源</Text>
                  <div style={{ marginTop: 5 }}>
                    <Tag color={kbInfo?.chunkConfig ? 'blue' : 'default'} bordered={false}>
                      {kbInfo?.chunkConfig ? '本库自定义' : '继承全局默认'}
                    </Tag>
                  </div>
                </div>
              </Col>
            </Row>

            <Text type="secondary" style={{ display: 'block', marginTop: 12, fontSize: 11 }}>
              只影响新登记的文档；已登记的文档要换切法，需要在文档列表里「重解析」并显式指定策略
            </Text>
          </div>

          {/* 解析配置（库级默认） */}
          <div
            style={{
              ...cardStyle,
              padding: '16px 18px',
              marginBottom: 24,
            }}
          >
            <div
              style={{
                display: 'flex',
                alignItems: 'center',
                justifyContent: 'space-between',
                gap: 16,
                flexWrap: 'wrap',
              }}
            >
              <div style={{ display: 'flex', alignItems: 'center', gap: 12 }}>
                <div
                  style={{
                    width: 36,
                    height: 36,
                    borderRadius: 9,
                    background: token.colorPrimaryBg,
                    color: token.colorPrimary,
                    display: 'flex',
                    alignItems: 'center',
                    justifyContent: 'center',
                  }}
                >
                  <FileTextOutlined />
                </div>
                <div>
                  <div className="kb-section-title">解析配置</div>
                  <Text type="secondary" style={{ fontSize: 12 }}>
                    清洗文档内容、给表格做自然语言版本、给向量补上下文
                  </Text>
                </div>
              </div>
              <Button onClick={openParseConfig}>编辑配置</Button>
            </div>

            <Row gutter={[12, 10]} style={{ marginTop: 16 }}>
              <Col xs={12} sm={8}>
                <div style={{ background: token.colorFillQuaternary, borderRadius: 8, padding: '10px 12px' }}>
                  <Text type="secondary" style={{ fontSize: 12 }}>已开启的清洗项</Text>
                  <div style={{ fontSize: 17, fontWeight: 600, marginTop: 3 }}>
                    {parseConfigEnabledCount(kbInfo?.parseConfig)} / 5
                  </div>
                </div>
              </Col>
              <Col xs={12} sm={8}>
                <div style={{ background: token.colorFillQuaternary, borderRadius: 8, padding: '10px 12px' }}>
                  <Text type="secondary" style={{ fontSize: 12 }}>表格双版本</Text>
                  <div style={{ marginTop: 5 }}>
                    <Tag color={kbInfo?.parseConfig?.tableDualVersion ? 'blue' : 'default'} bordered={false}>
                      {kbInfo?.parseConfig?.tableDualVersion ? '已开启' : '未开启'}
                    </Tag>
                  </div>
                </div>
              </Col>
              <Col xs={24} sm={8}>
                <div style={{ background: token.colorFillQuaternary, borderRadius: 8, padding: '10px 12px' }}>
                  <Text type="secondary" style={{ fontSize: 12 }}>配置来源</Text>
                  <div style={{ marginTop: 5 }}>
                    <Tag color={kbInfo?.parseConfig ? 'blue' : 'default'} bordered={false}>
                      {kbInfo?.parseConfig ? '本库自定义' : '全关（默认）'}
                    </Tag>
                  </div>
                </div>
              </Col>
            </Row>

            <Text type="secondary" style={{ display: 'block', marginTop: 12, fontSize: 11 }}>
              只影响新登记的文档；已登记的文档要生效，需要在文档列表里「重解析」。
              页眉页脚清洗仅对 PDF 生效（其它格式没有页边界，判不出跨页重复）。
            </Text>
          </div>

          {/* 文档管理 */}
          <div style={{ marginBottom: 12 }}>
            <div
              style={{
                display: 'flex',
                alignItems: 'center',
                justifyContent: 'space-between',
                gap: 12,
                flexWrap: 'wrap',
                marginBottom: 14,
              }}
            >
              <div>
                <Text className="kb-section-title">文档管理</Text>
                <Text type="secondary" style={{ marginLeft: 10, fontSize: 12 }}>
                  管理文档、查看索引进度与切片内容
                </Text>
              </div>
              <Space size={8} className="kb-header-actions">
                <Button onClick={() => { setReindexMode('vector'); setReindexForce(false); setReindexForceConfirmed(false); setReindexResult(null); }}>
                  重建向量
                </Button>
                <Button onClick={() => {
                  setReindexMode('rechunk');
                  setReindexForceConfirmed(false);
                  setReindexChunkConfig(CHUNK_CONFIG_DEFAULTS);
                  setReindexConfirmOverwrite(false);
                  setReindexResult(null);
                }}>
                  按新策略重切
                </Button>
                <Button
                  icon={<ExperimentOutlined />}
                  onClick={() => navigate(`/app/knowledge/test/${id}`)}
                >
                  检索测试
                </Button>
                <FileUploader
                  type="file"
                  buttonText="上传文档"
                  silentSuccess
                  onSuccess={async (fileInfo) => {
                    try {
                      const res = await http.post<{
                        docId?: string;
                        doc?: { docId: string };
                      }>(
                        `/knowledge-bases/${id}/documents`,
                        {
                          fileId: fileInfo.fileId,
                          fileName: fileInfo.fileName,
                          fileUrl: fileInfo.fileUrl,
                        },
                        { silent: true }
                      );
                      message.success('文档已登记，正在后台索引');
                      const docId = res?.docId ?? res?.doc?.docId;
                      if (docId) {
                        window.setTimeout(() => void fetchData(), 800);
                      }
                    } catch (error) {
                      if (error instanceof ApiError && error.code === 44005) {
                        const dupDocId =
                          (error.data as { docId?: string } | undefined)?.docId ??
                          (error.data as { doc?: { docId?: string } } | undefined)?.doc?.docId;
                        message.info(
                          dupDocId
                            ? '该文档已在此知识库中，未重复添加'
                            : '该文档已在此知识库中，无需重复上传'
                        );
                        void fetchData();
                        if (dupDocId) {
                          setExpandedRowKeys((prev) =>
                            prev.includes(dupDocId) ? prev : [...prev, dupDocId]
                          );
                        }
                        return;
                      }
                      if (error instanceof ApiError) {
                        message.error(error.message);
                      } else {
                        console.error('文档登记失败', error);
                        message.error('上传失败，请重试');
                      }
                    }
                    void fetchData();
                  }}
                />
              </Space>
            </div>

            {/* 搜索与筛选 */}
            <div
              style={{
                ...cardStyle,
                padding: 12,
                marginBottom: 12,
                display: 'flex',
                alignItems: 'center',
                gap: 10,
                flexWrap: 'wrap',
              }}
            >
              <Input
                allowClear
                prefix={<SearchOutlined style={{ color: token.colorTextQuaternary }} />}
                placeholder="搜索文档名称..."
                value={keyword}
                onChange={(e) => setKeyword(e.target.value)}
                style={{ width: 260, maxWidth: '100%' }}
              />
              <Select
                value={statusFilter}
                onChange={setStatusFilter}
                options={STATUS_FILTERS}
                style={{ width: 130 }}
              />
              <Text type="secondary" style={{ fontSize: 12 }}>
                {statusFilter === 'ALL' && !keywordQuery
                  ? `共 ${total} 条`
                  : `筛选出 ${total} 条`}
              </Text>
              <Tooltip title="刷新列表">
                <Button
                  type="text"
                  icon={<ReloadOutlined spin={loading} />}
                  onClick={() => void fetchData()}
                  aria-label="刷新列表"
                  style={{ marginLeft: 'auto' }}
                />
              </Tooltip>
            </div>
          </div>

          {/* 批量操作 */}
          {selectedCount > 0 && (
            <div
              style={{
                display: 'flex',
                alignItems: 'center',
                gap: 10,
                marginBottom: 12,
                padding: '10px 14px',
                background: token.colorPrimaryBg,
                border: `1px solid ${token.colorPrimaryBorder}`,
                borderRadius: 9,
                flexWrap: 'wrap',
              }}
            >
              <Text strong style={{ fontSize: 13, color: token.colorPrimary }}>
                已选择 {selectedCount} 项
              </Text>
              <div style={{ width: 1, height: 18, background: token.colorBorder }} />
              <Tooltip
                title={
                  canBatchReparse
                    ? undefined
                    : '仅失败或已就绪的文档可重新解析（处理中的文档正在索引，不能重建）'
                }
              >
                <span>
                  <Button
                    size="small"
                    disabled={!canBatchReparse}
                    onClick={() => setBatchReparseOpen(true)}
                  >
                    批量重新解析
                  </Button>
                </span>
              </Tooltip>
              <Button size="small" danger onClick={handleBatchDelete}>
                批量删除
              </Button>
              <Button
                size="small"
                type="text"
                onClick={() => setSelectedDocIds([])}
                style={{ marginLeft: 'auto' }}
              >
                取消选择
              </Button>
            </div>
          )}

          <Table
            columns={columns}
            dataSource={data}
            rowKey="docId"
            loading={loading}
            rowSelection={{
              selectedRowKeys: selectedDocIds,
              onChange: setSelectedDocIds,
            }}
            scroll={{ x: 'max-content' }}
            size="middle"
            pagination={{
              // 服务端分页：页码、每页条数都受控，不能用 antd 的本地分页
              current: docPage,
              pageSize: docPageSize,
              total: total,
              showSizeChanger: true,
              pageSizeOptions: ['10', '20', '50', '100'],
              onChange: (page, size) => {
                setDocPage(page);
                if (size !== docPageSize) setDocPageSize(size);
              },
              showTotal: (t, range) => `第 ${range[0]}-${range[1]} 条 / 共 ${t} 条`,
            }}
            locale={{
              emptyText:
                statusFilter === 'ALL' && !keyword.trim() ? (
                  <EmptyState
                    type="upload"
                    action={
                      <Text type="secondary" style={{ fontSize: 13 }}>
                        使用右上角「上传文档」添加 PDF / DOCX / Markdown / TXT
                      </Text>
                    }
                  />
                ) : (
                  <EmptyState
                    type="search"
                    description="没有找到符合条件的文档，请调整搜索词或筛选条件"
                  />
                ),
            }}
            expandable={{
              expandedRowKeys,
              onExpandedRowsChange: (keys) =>
                setExpandedRowKeys(keys as React.Key[]),
              expandedRowRender: (record) => (
                <div
                  style={{
                    display: 'flex',
                    gap: 24,
                    flexWrap: 'wrap',
                    fontSize: 12,
                    padding: '4px 8px',
                  }}
                >
                  <span><Text type="secondary">PDF 页数：</Text>{record.pageCount ?? '-'}</span>
                  <span><Text type="secondary">解析字符数：</Text>{record.parsedChars ?? '-'}</span>
                  <span><Text type="secondary">切片总字符数：</Text>{record.totalChars ?? '-'}</span>
                  <span>
                    <Text type="secondary">切分策略：</Text>
                    {record.chunkConfig
                      ? `${STRATEGY_LABEL[record.chunkConfig.strategy] ?? record.chunkConfig.strategy}` +
                        ` · ${record.chunkConfig.chunkSize}/${record.chunkConfig.overlap}`
                      : '默认（按字符）'}
                  </span>
                  {record.status === 'FAILED' && (
                    <>
                      <span><Text type="secondary">失败阶段：</Text>{record.errorStage || '-'}</span>
                      <span><Text type="secondary">失败原因：</Text>{record.failedReason || '-'}</span>
                    </>
                  )}
                  <span><Text type="secondary">docId：</Text>{record.docId}</span>
                </div>
              ),
            }}
          />
        </>
      )}

      {/* 文档切分预览 */}
      <Modal
        title={`切分预览${previewTarget ? `：${previewTarget.originalName}` : ''}`}
        open={previewTarget !== null}
        onCancel={() => setPreviewTarget(null)}
        footer={[
          <Button key="close" onClick={() => setPreviewTarget(null)}>关闭</Button>,
          <Button key="preview" type="primary" loading={previewLoading} onClick={() => void runChunkPreview()}>
            预览
          </Button>,
        ]}
        width={900}
      >
        <div style={{ marginTop: 12 }}>
          <Text strong>切分配置</Text>
          <div style={{ marginTop: 10 }}>
            <ChunkConfigForm
              value={previewChunkConfig}
              onChange={setPreviewChunkConfig}
              allowInherit
              inheritLabel="沿用配置快照链"
            />
          </div>
          <div style={{ marginTop: 16 }}>
            <Checkbox
              checked={previewParseConfig !== null}
              onChange={(e) => setPreviewParseConfig(e.target.checked ? (kbInfo?.parseConfig ?? PARSE_CONFIG_DEFAULTS) : null)}
            >
              指定解析配置（不勾选 = 按文档快照、库级配置及全局配置继承）
            </Checkbox>
            {previewParseConfig && (
              <div style={{ marginTop: 10 }}>
                <ParseConfigForm value={previewParseConfig} onChange={setPreviewParseConfig} />
              </div>
            )}
          </div>
        </div>
        {previewResult && (
          <div style={{ marginTop: 20 }}>
            {previewResult.truncated && (
              <div style={{ marginBottom: 12, padding: 10, background: token.colorWarningBg, borderRadius: 8 }}>
                <Text type="warning">结果超过显示上限，仅显示前 200 块</Text>
              </div>
            )}
            <Space wrap style={{ marginBottom: 12 }}>
              <Tag color="blue">总块数：{previewResult.totalChunks}</Tag>
              <Tag>总字符数：{previewResult.totalChars}</Tag>
              <Tag>当前展示：{previewResult.chunks.length}</Tag>
            </Space>
            <Table
              size="small"
              rowKey="chunkOrd"
              pagination={{ pageSize: 10, showSizeChanger: true }}
              dataSource={previewResult.chunks}
              scroll={{ x: 760, y: 360 }}
              columns={[
                { title: '#', dataIndex: 'chunkOrd', width: 60 },
                { title: '页码', width: 90, render: (_, item) => item.pageStart == null ? '-' : item.pageStart === item.pageEnd ? item.pageStart : `${item.pageStart}-${item.pageEnd}` },
                { title: '块类型', dataIndex: 'blockTypes', width: 150, render: (types: string[]) => types?.join('、') || '-' },
                { title: '内容摘要', dataIndex: 'content', ellipsis: true },
                { title: '长度', dataIndex: 'charCount', width: 80 },
              ]}
            />
          </div>
        )}
      </Modal>

      {/* 库级重建索引 */}
      <Modal
        title={reindexMode === 'rechunk' ? '按新策略重切' : '重建向量'}
        open={reindexMode !== null}
        onCancel={() => !reindexLoading && setReindexMode(null)}
        onOk={() => void submitReindex()}
        confirmLoading={reindexLoading}
        okText={reindexLoading ? '处理中…' : '开始执行'}
        cancelText="关闭"
        okButtonProps={{
          danger: reindexMode === 'vector' ? reindexForce : reindexMode === 'rechunk' && reindexConfirmOverwrite,
          disabled:
            (reindexMode === 'vector' && reindexForce && !reindexForceConfirmed) ||
            (reindexMode === 'rechunk' &&
              (kbStats?.readyDocs ?? data.filter((d) => d.status === 'READY').length) > 0 &&
              !reindexConfirmOverwrite),
        }}
        width={680}
      >
        {reindexMode === 'vector' ? (
          <div style={{ marginTop: 12 }}>
            <Checkbox checked={reindexForce} onChange={(e) => setReindexForce(e.target.checked)}>
              强制重建：先删除该知识库全部向量，再重新生成
            </Checkbox>
            {reindexForce && (
              <div style={{ marginTop: 12, padding: 12, background: token.colorErrorBg, borderRadius: 8 }}>
                <Text type="danger">危险操作：将删除该知识库现有全部向量后重建，请确认向量模型配置可用。</Text>
                <div style={{ marginTop: 10 }}>
                  <Checkbox checked={reindexForceConfirmed} onChange={(e) => setReindexForceConfirmed(e.target.checked)}>
                    我已了解全量删除向量的影响，确认继续
                  </Checkbox>
                </div>
              </div>
            )}
          </div>
        ) : reindexMode === 'rechunk' ? (
          <div style={{ marginTop: 12 }}>
            <Text type="secondary">指定新切分策略后，将对知识库文档重新切分。未指定时沿用各文档自己的配置快照。</Text>
            <div style={{ marginTop: 14 }}>
              <ChunkConfigForm value={reindexChunkConfig} onChange={setReindexChunkConfig} />
            </div>
            {(kbStats?.readyDocs ?? data.filter((d) => d.status === 'READY').length) > 0 && (
              <div style={{ marginTop: 14, padding: 12, background: token.colorErrorBg, borderRadius: 8 }}>
                <Text type="danger">
                  当前知识库包含 READY 文档。重切可能覆盖手工编辑的切片，必须明确确认后才能继续。
                </Text>
                <div style={{ marginTop: 10 }}>
                  <Checkbox checked={reindexConfirmOverwrite} onChange={(e) => setReindexConfirmOverwrite(e.target.checked)}>
                    我确认覆盖 READY 文档的现有手工切片
                  </Checkbox>
                </div>
              </div>
            )}
          </div>
        ) : null}
        {reindexTimedOut && (
          <div style={{ marginTop: 14, padding: 10, background: token.colorWarningBg, borderRadius: 8 }}>
            <Text type="warning">仍在后台处理中，稍后刷新页面查看文档状态。</Text>
          </div>
        )}
        {reindexResult && (
          <div style={{ marginTop: 18 }}>
            <Space wrap>
              <Tag color="success">处理文档：{reindexResult.processed}</Tag>
              <Tag>处理切片：{reindexResult.processedChunks}</Tag>
              <Tag color="warning">跳过：{reindexResult.skipped}</Tag>
              <Tag color={reindexResult.failed ? 'error' : 'default'}>失败：{reindexResult.failed}</Tag>
              <Tag>耗时：{reindexResult.costMs} ms</Tag>
            </Space>
            {reindexResult.failedDocIds?.length > 0 && (
              <div style={{ marginTop: 10 }}>
                <Text type="danger" style={{ fontSize: 12 }}>
                  失败文档：{reindexResult.failedDocIds.join('、')}
                </Text>
              </div>
            )}
            {reindexResult.issues?.length > 0 && (
              <Table
                size="small"
                rowKey={(item, index) => `${item.documentId ?? 'kb'}-${item.stage}-${index}`}
                pagination={false}
                dataSource={reindexResult.issues}
                style={{ marginTop: 12 }}
                columns={[
                  { title: '文档 ID', dataIndex: 'documentId', width: 120, render: (v) => v ?? '-' },
                  { title: '阶段', dataIndex: 'stage', width: 80 },
                  { title: '错误码', dataIndex: 'code', width: 80, render: (v) => v ?? '-' },
                  { title: '原因', dataIndex: 'reason' },
                ]}
              />
            )}
            <Button
              style={{ marginTop: 12 }}
              onClick={() => {
                void navigator.clipboard.writeText(JSON.stringify(reindexResult, null, 2))
                  .then(() => message.success('重建结果 JSON 已复制'))
                  .catch(() => message.error('复制失败，请检查浏览器剪贴板权限'));
              }}
            >
              复制结果 JSON
            </Button>
          </div>
        )}
      </Modal>

      {/* 检索配置编辑弹窗 */}
      <Modal
        title="编辑检索配置"
        open={retrieveConfigOpen}
        onCancel={() => setRetrieveConfigOpen(false)}
        onOk={() => void saveRetrieveConfig()}
        confirmLoading={retrieveSaving}
        okText="保存配置"
        cancelText="取消"
        okButtonProps={{ 'aria-label': 'save-retrieve-config' }}
        width={520}
        footer={[
          <Button
            key="clear"
            onClick={() => void clearRetrieveConfig()}
            disabled={
              kbInfo?.defaultTopK == null &&
              kbInfo?.defaultScoreThreshold == null &&
              kbInfo?.hybridAlpha == null
            }
          >
            恢复全局默认
          </Button>,
          <Button key="cancel" onClick={() => setRetrieveConfigOpen(false)}>
            取消
          </Button>,
          <Button
            key="ok"
            type="primary"
            loading={retrieveSaving}
            onClick={() => void saveRetrieveConfig()}
          >
            保存配置
          </Button>,
        ]}
      >
        <div style={{ marginTop: 20 }}>
          <Text type="secondary" style={{ fontSize: 12 }}>
            修改后立即生效，无需重新索引文档
          </Text>
          <div style={{ marginTop: 18 }}>
            <RetrievalConfigPanel
              value={retrieveDraft}
              onChange={setRetrieveDraft}
              globalDefaults={{ topK: 5, minScore: 0.35 }}
            />
          </div>
          <div
            style={{
              marginTop: 20,
              padding: 12,
              background: token.colorFillQuaternary,
              borderRadius: 8,
            }}
          >
            <Text type="secondary" style={{ fontSize: 12 }}>
              Agent 绑定时设置的检索参数会覆盖这里的值。将来如需恢复全局默认，可清空本库自定义配置。
            </Text>
          </div>
        </div>
      </Modal>

      {/* 单文档重新解析：可顺带指定切分策略（文档级覆盖） */}
      <Modal
        title={reparseTarget?.status === 'READY' ? '重新解析（重建索引）' : '重新解析'}
        open={reparseTarget !== null}
        onCancel={() => setReparseTarget(null)}
        onOk={() => {
          const target = reparseTarget;
          setReparseTarget(null);
          if (target) void doReparse(target.docId, target.status === 'READY');
        }}
        okText="开始重新解析"
        cancelText="取消"
        okButtonProps={{ danger: reparseTarget?.status === 'READY' }}
        width={560}
      >
        <div style={{ marginTop: 16 }}>
          {reparseTarget?.status === 'READY' && (
            <div
              style={{
                marginBottom: 16,
                padding: 12,
                background: token.colorErrorBg,
                borderRadius: 8,
              }}
            >
              <Text style={{ fontSize: 13, color: token.colorError }}>
                该文档当前处于「已就绪」状态。重建索引会先删除现有全部切片与向量再重新生成，
                手工编辑过的切片内容会丢失且无法恢复。
              </Text>
            </div>
          )}
          <Text type="secondary" style={{ fontSize: 12 }}>
            切分策略：不选则沿用该文档原来的切法（文档快照），再退到库级默认。
          </Text>
          <div style={{ marginTop: 12 }}>
            <ChunkConfigForm
              value={reparseChunkConfig ?? { ...CHUNK_CONFIG_DEFAULTS, strategy: 'inherit' }}
              onChange={setReparseChunkConfig}
              allowInherit
              inheritLabel="沿用原配置"
            />
          </div>
          <div style={{ marginTop: 18 }}>
            <Checkbox
              checked={reparseParseConfig !== null}
              onChange={(e) =>
                setReparseParseConfig(
                  e.target.checked ? PARSE_CONFIG_DEFAULTS : null
                )
              }
            >
              同时指定解析配置（不勾 = 沿用该文档原来的解析快照）
            </Checkbox>
            {reparseParseConfig && (
              <div style={{ marginTop: 10 }}>
                <ParseConfigForm
                  value={reparseParseConfig}
                  onChange={setReparseParseConfig}
                />
              </div>
            )}
          </div>
        </div>
      </Modal>

      {/* 库级默认切片配置弹窗 */}
      <Modal
        title="编辑切片配置"
        open={chunkConfigOpen}
        onCancel={() => setChunkConfigOpen(false)}
        onOk={() => void saveChunkConfig()}
        confirmLoading={chunkConfigSaving}
        okText="保存配置"
        cancelText="取消"
        width={560}
        footer={[
          <Button key="clear" onClick={() => void clearChunkConfig()} disabled={!kbInfo?.chunkConfig}>
            恢复全局默认
          </Button>,
          <Button key="cancel" onClick={() => setChunkConfigOpen(false)}>
            取消
          </Button>,
          <Button key="ok" type="primary" loading={chunkConfigSaving} onClick={() => void saveChunkConfig()}>
            保存配置
          </Button>,
        ]}
      >
        <div style={{ marginTop: 20 }}>
          <Text type="secondary" style={{ fontSize: 12 }}>
            这里配的是新登记文档的默认切法。已登记的文档不会被静默改掉 ——
            要换切法请在文档列表里重解析并显式指定策略。
          </Text>
          <div style={{ marginTop: 18 }}>
            <ChunkConfigForm value={chunkConfigDraft} onChange={setChunkConfigDraft} />
          </div>
        </div>
      </Modal>

      {/* 库级解析配置弹窗 */}
      <Modal
        title="编辑解析配置"
        open={parseConfigOpen}
        onCancel={() => setParseConfigOpen(false)}
        confirmLoading={parseConfigSaving}
        okText="保存配置"
        cancelText="取消"
        width={560}
        footer={[
          <Button key="clear" onClick={() => void clearParseConfig()} disabled={!kbInfo?.parseConfig}>
            恢复默认（全关）
          </Button>,
          <Button key="cancel" onClick={() => setParseConfigOpen(false)}>
            取消
          </Button>,
          <Button
            key="ok"
            type="primary"
            loading={parseConfigSaving}
            onClick={() => void saveParseConfig()}
          >
            保存配置
          </Button>,
        ]}
      >
        <div style={{ marginTop: 20 }}>
          <Text type="secondary" style={{ fontSize: 12 }}>
            这里配的是新登记文档的默认解析行为。已登记的文档不会被静默改掉 ——
            要让它们生效请在文档列表里重解析。
          </Text>
          <div style={{ marginTop: 18 }}>
            <ParseConfigForm value={parseConfigDraft} onChange={setParseConfigDraft} />
          </div>
        </div>
      </Modal>

      {/* 批量重新解析的确认弹窗 */}
      <Modal
        title="确认批量重建索引？"
        open={batchReparseOpen}
        onCancel={() => setBatchReparseOpen(false)}
        onOk={confirmBatchReparse}
        okText="确认重建"
        cancelText="取消"
        okButtonProps={{ danger: true }}
      >
        <Text type="secondary" style={{ fontSize: 13 }}>
          将对所选的 {selectedCount} 个文档重建索引。
        </Text>
        {selectedHasReady && (
          <div
            style={{
              marginTop: 12,
              padding: 12,
              background: token.colorErrorBg,
              borderRadius: 8,
            }}
          >
            <Text style={{ fontSize: 13, color: token.colorError }}>
              其中包含已就绪的文档：它们的现有切片与向量会被删除后重建，
              手工编辑过的切片内容将丢失且无法恢复。
            </Text>
          </div>
        )}
        <div style={{ marginTop: 16 }}>
          <Text strong style={{ fontSize: 13 }}>
            切分策略（统一应用到所选文档）
          </Text>
          <div style={{ marginTop: 10 }}>
            <ChunkConfigForm
              value={batchChunkConfig ?? CHUNK_CONFIG_DEFAULTS}
              onChange={(next) =>
                setBatchChunkConfig(next.strategy === 'inherit' ? null : next)
              }
              allowInherit
              inheritLabel="沿用各文档现有策略"
            />
          </div>
        </div>
        <div style={{ marginTop: 16 }}>
          <Checkbox
            checked={batchParseConfig !== null}
            onChange={(e) =>
              setBatchParseConfig(e.target.checked ? PARSE_CONFIG_DEFAULTS : null)
            }
          >
            同时指定解析配置（不勾 = 各文档沿用现有解析快照）
          </Checkbox>
          {batchParseConfig && (
            <div style={{ marginTop: 10 }}>
              <ParseConfigForm value={batchParseConfig} onChange={setBatchParseConfig} />
            </div>
          )}
        </div>
      </Modal>
    </div>
  );
}

export default KnowledgeDetailPage;
