import { useState, useEffect, useCallback, useMemo, useRef } from 'react';
import {
  Typography, Button, Table, Tag, Space, Select, Progress, Tooltip,
  theme, Modal, Row, Col, Input, Checkbox, Drawer, 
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
  chunkPreview,
  type ChunkPreviewResult,
  type DocumentImpact,
} from '@/api/document';
import {
  setKnowledgeBaseStatus,
  classifyUnavailableKb,
  businessCode,
  reindexKnowledgeBase,
  getKnowledgeBaseIndexHealth,
  getKnowledgeBaseRetrieveTraces,
  type ReindexResult,
  type UnavailableKind,
  type IndexHealthResult,
  type RetrieveTraceItem,
} from '@/api/knowledge';
import FileUploader, {type UploadedFileInfo} from '@/components/FileUploader';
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
  /** 库级单文档命中上限；null = 继承全局默认（默认 2）；0 = 该库显式关闭限额 */
  maxHitsPerDocument?: number | null;
  /** 邻窗扩展数量：0 = 关闭，1 = 前后各扩展 1 条，2 = 前后各扩展 2 条 */
  expandNeighbors?: number | null;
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
  parseConfig?: ParseConfigValue | null;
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

function failedDocumentHint(stage?: string | null, reason?: string | null): string {
  const detail = reason?.toLowerCase() ?? '';
  if (/无可提取|无可索引|解析结果为空|未提取|no text|empty text/.test(detail)) {
    return '未提取到文本。扫描版 PDF 请先转为可选中文本的文件，再上传重试。';
  }
  if (/40401|模型.*(不存在|停用|不可用)|model.*(not found|disabled)|api.?key|unauthorized|401|quota|余额|额度/.test(detail)) {
    return '模型配置或额度不可用，请到模型管理核查配置与额度，再手动重试。';
  }
  if (stage?.toUpperCase() === 'PARSING'
    && /fileurl|oss|accessdenied|403|文件.*(读取|下载|访问)|fetch.*file/.test(detail)) {
    return '原文件无法读取，请检查文件来源和访问权限；原文件失效时请重新上传。';
  }
  if (/timeout|timed out|超时|429|502|503|限流|temporar/.test(detail)) {
    return '上游服务暂时未完成处理，请稍后手动重试；若持续失败，请检查服务状态。';
  }
  switch (stage?.toUpperCase()) {
    case 'PARSING': return '读取或解析文件失败，请检查文件是否可访问、格式是否正确后重试。';
    case 'CHUNKING': return '切分文档失败，请检查切分参数和文档内容后重试。';
    case 'EMBEDDING': return '向量化失败，请检查模型配置和服务状态后重试。';
    default: return '处理失败，请检查文件与模型配置后重试。';
  }
}

function reindexIssueHint(issue: ReindexResult['issues'][number]): string {
  // 业务码对应的是可执行动作，不能被通用的“处理失败”覆盖。
  if (issue.code === 44002) return '需要确认覆盖已就绪文档的现有切片后重试。';
  if (issue.code === 44003) {
    return '向量维度与索引配置不匹配，请检查模型维度后再重建。';
  }
  if (issue.code === 44018) return failedDocumentHint('PARSING', '未提取到文本');
  return issue.reason || '处理失败，请检查文档与模型配置后重试。';
}

function KnowledgeDetailPage() {
  const { id } = useParams();
  const navigate = useNavigate();
  const { token } = theme.useToken();

  const [data, setData] = useState<DocItem[]>([]);
  const [total, setTotal] = useState(0);
  const [loading, setLoading] = useState(true);
  const [loadFailed, setLoadFailed] = useState(false);
  /** 库读不到时的成因；null = 可读 */
  const [kbUnavailable, setKbUnavailable] = useState<UnavailableKind | null>(null);
  /** 「重新启用」按钮的等待态 */
  const [enabling, setEnabling] = useState(false);
  const [kbInfo, setKbInfo] = useState<KbInfo | null>(null);
  const [kbStats, setKbStats] = useState<KbStats | null>(null);
  // 索引健康检查
  const [indexHealth, setIndexHealth] = useState<IndexHealthResult | null>(null);
  const [indexHealthLoading, setIndexHealthLoading] = useState(false);
  const [indexHealthError, setIndexHealthError] = useState(false);
  const [indexHealthRefresh, setIndexHealthRefresh] = useState(0);
  const [indexHealthDrawerOpen, setIndexHealthDrawerOpen] = useState(false);
  const [indexHealthPage, setIndexHealthPage] = useState(1);
  // 检索记录
  const [retrieveTraceDrawerOpen, setRetrieveTraceDrawerOpen] = useState(false);
  const [retrieveTraces, setRetrieveTraces] = useState<RetrieveTraceItem[]>([]);
  const [retrieveTraceLoading, setRetrieveTraceLoading] = useState(false);
  const [retrieveTraceError, setRetrieveTraceError] = useState(false);
  const [retrieveTracePage, setRetrieveTracePage] = useState(1);
  const [retrieveTraceTotal, setRetrieveTraceTotal] = useState(0);
  const retrieveTraceRequestRef = useRef(0);

  const [modelInfo, setModelInfo] = useState<EmbeddingModelInfo | null>(null);
  const [modelReadFailed, setModelReadFailed] = useState(false);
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
    maxHitsPerDocument: null,
    expandNeighbors: 0,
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
  const [previewTarget, setPreviewTarget] = useState<DocItem | null>(null);
  const [previewChunkConfig, setPreviewChunkConfig] = useState<ChunkConfigValue | null>(null);
  const [previewParseConfig, setPreviewParseConfig] = useState<ParseConfigValue | null>(null);
  const [previewResult, setPreviewResult] = useState<ChunkPreviewResult | null>(null);
  const [previewLoading, setPreviewLoading] = useState(false);
  const [previewError, setPreviewError] = useState<string | null>(null);
  const previewRequestRef = useRef(0);
  /** 列表加载序号：翻页/筛选/搜索连发时只认最后一次响应，避免旧响应覆盖新页 */
  const fetchRequestRef = useRef(0);
  const [reindexMode, setReindexMode] = useState<'vectors' | 'rechunk' | null>(null);
  const [reindexForce, setReindexForce] = useState(false);
  const [reindexChunkConfig, setReindexChunkConfig] = useState<ChunkConfigValue>(CHUNK_CONFIG_DEFAULTS);
  const [reindexConfirmOverwrite, setReindexConfirmOverwrite] = useState(false);
  const [reindexRunning, setReindexRunning] = useState(false);
  const [reindexResult, setReindexResult] = useState<ReindexResult | null>(null);
  const [reindexError, setReindexError] = useState<string | null>(null);
  const reindexRequestRef = useRef(0);
  const [progressMap, setProgressMap] = useState<Record<string, IndexStatus>>({});
  const [pollWarning, setPollWarning] = useState(false);
  const [pollRefresh, setPollRefresh] = useState(0);
  const [expandedRowKeys, setExpandedRowKeys] = useState<React.Key[]>([]);
  const [selectedDocIds, setSelectedDocIds] = useState<React.Key[]>([]);

  // 上传完成、等待填写元数据的文件
  const [pendingUpload, setPendingUpload] =useState<UploadedFileInfo | null>(null);

// 元数据编辑行
  const [metadataRows, setMetadataRows] = useState<
    Array<{
      key: string;
      value: string;
      type: 'string' | 'number' | 'boolean';
    }>
  >([{ key: '', value: '', type: 'string' }]);

  const [registeringDocument, setRegisteringDocument] = useState(false);

  const fetchData = useCallback(async () => {
    if (!id) return;
    const requestId = ++fetchRequestRef.current;
    setLoading(true);
    setLoadFailed(false);
    setKbUnavailable(null);

    // 详情与文档列表并行发出，但两者都**静默**：
    // 之前用 Promise.all + 非静默请求，任一失败就整块跳到 catch，
    // 而每个失败请求都会由 axios 拦截器各弹一个红 toast ——
    // 一个停用的库能同时弹出 4 个「知识库不存在」，把一个正常状态吹成了 4 个错误。
    // 现在错误一律由本页判定：要么渲染空态，要么提示一次。
    const [infoResult, docResult] = await Promise.allSettled([
      http.get<KbInfo>(`/knowledge-bases/${id}`, { silent: true }),
      http.get<{ list: DocItem[]; total: number }>(
        `/knowledge-bases/${id}/documents`,
        {
          silent: true,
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

    // 旧请求的响应一律丢弃：翻到第 3 页时第 1 页的慢响应不能覆盖列表与统计
    if (requestId !== fetchRequestRef.current) return;

    // 详情拿不到 = 整页不可读（不存在 / 已软删 / 已停用 / 不属于当前用户）。
    if (infoResult.status === 'rejected') {
      const error = infoResult.reason;
      if (error instanceof ApiError && error.code === 44001) {
        const kind = await classifyUnavailableKb(id);
        if (requestId !== fetchRequestRef.current) return;
        console.warn(`知识库不可读（${kind}）`, error.message);
        setKbUnavailable(kind);
        setKbInfo(null);
        setKbStats(null);
        setData([]);
        setTotal(0);
        setModelInfo(null);
        setModelReadFailed(false);
        setLoading(false);
        return;
      }
      console.error('获取知识库详情失败', error);
      setLoadFailed(true);
      setLoading(false);
      return;
    }

    const infoRes = infoResult.value;
    setKbInfo(infoRes);

    if (docResult.status === 'fulfilled') {
      setData(docResult.value?.list || []);
      setTotal(docResult.value?.total || 0);
    } else {
      console.error('查询文档列表失败', docResult.reason);
      setData([]);
      setTotal(0);
      message.error('文档列表加载失败，请刷新重试');
    }

    // 统计与模型信息并行。统计失败只降级（卡片显示占位），不弹 toast：
    // 页面已经能表达「没有数据」，再叠一个红框只是噪声。
    const [statsResult, modelResult] = await Promise.allSettled([
      http.get<KbStats>(`/knowledge-bases/${id}/stats`, { silent: true }),
      infoRes?.embeddingModelId
        ? http.get<EmbeddingModelInfo>(`/models/${infoRes.embeddingModelId}`, { silent: true })
        : Promise.resolve(null),
    ]);

    if (statsResult.status === 'fulfilled') {
      if (requestId === fetchRequestRef.current) setKbStats(statsResult.value);
    } else {
      console.error('查询知识库统计失败', statsResult.reason);
      if (requestId === fetchRequestRef.current) setKbStats(null);
    }

    if (modelResult.status === 'fulfilled') {
      if (requestId !== fetchRequestRef.current) return;
      setModelInfo(modelResult.value);
      setModelReadFailed(false);
    } else {
      // 模型不可读时保留知识库页面，提示用户检查模型配置或找管理员处理。
      console.error('查询向量模型配置失败', modelResult.reason);
      if (requestId !== fetchRequestRef.current) return;
      setModelInfo(null);
      setModelReadFailed(true);
    }

    setLoading(false);
  }, [id, docPage, docPageSize, statusFilter, keywordQuery]);

  // 索引健康检查：独立请求，避免健康检查失败影响知识库详情和文档列表
  useEffect(() => {
    if (!id || kbUnavailable) {
      setIndexHealth(null);
      return;
    }

    let cancelled = false;

    const fetchIndexHealth = async () => {
      setIndexHealthLoading(true);
      setIndexHealthError(false);

      try {
        const result = await getKnowledgeBaseIndexHealth(
          id,
          { page:indexHealthPage, pageSize: 20 },
          { silent: true }
        );

        if (!cancelled) {
          setIndexHealth(result);
        }
      } catch (error) {
        if (!cancelled) {
          console.error('索引健康检查失败', error);
          setIndexHealth(null);
          setIndexHealthError(true);
        }
      } finally {
        if (!cancelled) {
          setIndexHealthLoading(false);
        }
      }
    };

    void fetchIndexHealth();

    return () => {
      cancelled = true;
    };
  }, [id, kbUnavailable, indexHealthRefresh, indexHealthPage]);

  // 检索记录刷新序号
  const [retrieveTraceRefresh, setRetrieveTraceRefresh] = useState(0);

  // 检索记录：仅在抽屉打开时请求，翻页时重新请求
  useEffect(() => {
    if (!id || !retrieveTraceDrawerOpen) return;

    const requestId = ++retrieveTraceRequestRef.current;

    const fetchRetrieveTraces = async () => {
      setRetrieveTraceLoading(true);
      setRetrieveTraceError(false);

      try {
        const result = await getKnowledgeBaseRetrieveTraces(
          id,
          {
            page: retrieveTracePage,
            pageSize: 20,
          },
          { silent: true }
        );

        if (requestId !== retrieveTraceRequestRef.current) return;

        setRetrieveTraces(result.list ?? []);
        setRetrieveTraceTotal(result.total ?? 0);
      } catch (error) {
        if (requestId !== retrieveTraceRequestRef.current) return;

        console.error('检索记录加载失败', error);
        setRetrieveTraces([]);
        setRetrieveTraceTotal(0);
        setRetrieveTraceError(true);
      } finally {
        if (requestId === retrieveTraceRequestRef.current) {
          setRetrieveTraceLoading(false);
        }
      }
    };

    void fetchRetrieveTraces();

    return () => {
      if (requestId === retrieveTraceRequestRef.current) {
        retrieveTraceRequestRef.current += 1;
      }
    };
  }, [
    id,
    retrieveTraceDrawerOpen,
    retrieveTracePage,
    retrieveTraceRefresh,
  ]);

  const submitDocumentRegistration = async () => {
    if (!id || !pendingUpload) return;

    const metadata: Record<string, string | number | boolean> = {};

    for (const row of metadataRows) {
      const key = row.key.trim();

      // 空行不提交
      if (!key) continue;

      if (Object.prototype.hasOwnProperty.call(metadata, key)) {
        message.error(`元数据键「${key}」重复，请修改`);
        return;
      }

      if (row.type === 'number') {
        const value = Number(row.value);

        if (row.value.trim() === '' || !Number.isFinite(value)) {
          message.error(`「${key}」的值必须是有效数字`);
          return;
        }

        metadata[key] = value;
      } else if (row.type === 'boolean') {
        if (row.value !== 'true' && row.value !== 'false') {
          message.error(`「${key}」的值必须是 true 或 false`);
          return;
        }

        metadata[key] = row.value === 'true';
      } else {
        metadata[key] = row.value;
      }
    }

    setRegisteringDocument(true);

    try {
      const res = await http.post<{
        docId?: string;
        doc?: { docId: string };
      }>(
        `/knowledge-bases/${id}/documents`,
        {
          fileId: pendingUpload.fileId,
          fileName: pendingUpload.fileName,
          fileUrl: pendingUpload.fileUrl,
          metadata,
        },
        { silent: true }
      );

      message.success('文档已登记，正在后台索引');

      const docId = res?.docId ?? res?.doc?.docId;

      setPendingUpload(null);
      setMetadataRows([{ key: '', value: '', type: 'string' }]);

      if (docId) {
        window.setTimeout(() => void fetchData(), 800);
      } else {
        void fetchData();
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

        setPendingUpload(null);
        setMetadataRows([{ key: '', value: '', type: 'string' }]);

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
        message.error('文档登记失败，请重试');
      }
    } finally {
      setRegisteringDocument(false);
    }
  };

  /**
   * 重新启用被停用的库。
   *
   * 停用只改 status，库内文档/切片/向量都还在，重新启用即可恢复召回，
   * 不需要重建索引。
   */
  const enableKb = useCallback(async () => {
    if (!id) return;
    setEnabling(true);
    try {
      await setKnowledgeBaseStatus(id, 'ACTIVE', { silent: true });
      message.success('已重新启用');
      void fetchData();
    } catch (e) {
      console.error('重新启用知识库失败', e);
      message.error(e instanceof ApiError ? e.message : '重新启用失败，请稍后重试');
    } finally {
      setEnabling(false);
    }
  }, [id, fetchData]);

  useEffect(() => {
    void fetchData();
    return () => { fetchRequestRef.current += 1; };
  }, [fetchData]);

  useEffect(() => {
    setProgressMap({});
    setPreviewTarget(null);
    setPreviewResult(null);
    setPreviewLoading(false);
    setReindexMode(null);
    setReindexRunning(false);
    setReindexResult(null);
    setReindexError(null);
    setSelectedDocIds([]);
    return () => {
      previewRequestRef.current += 1;
      reindexRequestRef.current += 1;
    };
  }, [id]);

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
    () => data.filter((d) => d.kbId === id && PROCESSING_STATES.includes(d.status)).map((d) => d.docId),
    [data, id]
  );
  const processingKey = processingIds.join(',');

  useEffect(() => {
    if ((!processingKey && !reindexRunning) || !id || kbUnavailable) {
      setPollWarning(false);
      return;
    }
    const pending = new Set(processingKey ? processingKey.split(',') : []);
    let cancelled = false;
    let inFlight = false;
    let failures = 0;
    let timer: number | undefined;
    const controller = new AbortController();

    const tick = async () => {
      if (cancelled || inFlight || document.hidden) return;
      window.clearTimeout(timer);
      inFlight = true;
      const ids = [...pending];
      const patch: Record<string, IndexStatus> = {};
      let failed = false;
      let nextIndex = 0;
      // 每轮最多四路查询；大量文档也不向后端瞬时发出一整页请求。
      const worker = async () => {
        while (nextIndex < ids.length && !cancelled && !document.hidden) {
          const docId = ids[nextIndex++];
          try {
            patch[docId] = await http.get<IndexStatus>(`/documents/${docId}/index-status`, {
              silent: true, signal: controller.signal,
            });
          } catch {
            failed = true;
          }
        }
      };
      await Promise.all(Array.from({ length: Math.min(ids.length, 4) }, worker));
      if (reindexRunning && !cancelled && !document.hidden) {
        try {
          const stats = await http.get<KbStats>(`/knowledge-bases/${id}/stats`, {
            silent: true, signal: controller.signal,
          });
          if (!cancelled) setKbStats(stats);
        } catch {
          failed = true;
        }
      }
      inFlight = false;
      if (cancelled) return;
      setProgressMap((prev) => ({ ...prev, ...patch }));
      const completed = Object.values(patch).filter((r) => r.status === 'READY' || r.status === 'FAILED');
      completed.forEach((r) => pending.delete(r.docId));
      setData((prev) => prev.map((doc) => patch[doc.docId]
        ? { ...doc, status: patch[doc.docId].status as DocItem['status'],
            failedReason: patch[doc.docId].failedReason, errorStage: patch[doc.docId].errorStage }
        : doc));
      setPollWarning(failed);
      failures = failed ? failures + 1 : 0;
      if (completed.length > 0) void fetchData();
      if (!document.hidden && (pending.size > 0 || reindexRunning)) {
        timer = window.setTimeout(() => void tick(), Math.min(3000 * 2 ** failures, 30000));
      }
    };

    const onVisibilityChange = () => {
      window.clearTimeout(timer);
      if (!document.hidden) void tick();
    };
    document.addEventListener('visibilitychange', onVisibilityChange);
    void tick();
    return () => {
      cancelled = true;
      controller.abort();
      window.clearTimeout(timer);
      document.removeEventListener('visibilitychange', onVisibilityChange);
    };
  }, [processingKey, fetchData, reindexRunning, id, kbUnavailable, pollRefresh]);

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
      maxHitsPerDocument: kbInfo.maxHitsPerDocument ?? null,
      expandNeighbors: kbInfo.expandNeighbors ?? 0,
    });
    setRetrieveConfigOpen(true);
  }, [kbInfo]);

  const saveRetrieveConfig = useCallback(async () => {
    if (!kbInfo) return;
    try {
      setRetrieveSaving(true);
      // 全量覆盖语义：三项一起发，null 就是「清空 → 继承全局」
      await http.put(`/knowledge-bases/${kbInfo.kbId}/retrieve-config`, {
        topK: retrieveDraft.topK,
        scoreThreshold: retrieveDraft.scoreThreshold,
        hybridAlpha: retrieveDraft.hybridAlpha,
        maxHitsPerDocument: retrieveDraft.maxHitsPerDocument,
        expandNeighbors: retrieveDraft.expandNeighbors ?? 0,
      });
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
        maxHitsPerDocument: null,
        expandNeighbors: 0,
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
    // 解析配置也要一起清：否则上一次勾选的值会静默套到下一次重解析的另一个文档上
    setReparseParseConfig(null);
  }, []);

  const openPreview = useCallback((record: DocItem) => {
    previewRequestRef.current += 1;
    setPreviewTarget(record);
    setPreviewChunkConfig(null);
    setPreviewParseConfig(null);
    setPreviewResult(null);
    setPreviewError(null);
    setPreviewLoading(false);
  }, []);

  const closePreview = useCallback(() => {
    previewRequestRef.current += 1;
    setPreviewTarget(null);
    setPreviewLoading(false);
  }, []);

  const runPreview = useCallback(async () => {
    if (!id || !previewTarget) return;
    const requestId = ++previewRequestRef.current;
    setPreviewLoading(true);
    setPreviewResult(null);
    setPreviewError(null);
    try {
      const chunkConfig = previewChunkConfig
        ? chunkConfigForRequest(previewChunkConfig) : null;
      const result = await chunkPreview(id, previewTarget.docId, {
        ...(chunkConfig ? { chunkConfig } : {}),
        ...(previewParseConfig ? { parseConfig: previewParseConfig } : {}),
      });
      if (requestId === previewRequestRef.current) setPreviewResult(result);
    } catch (error) {
      if (requestId !== previewRequestRef.current) return;
      console.error('切分预览失败', error);
      const code = businessCode(error);
      setPreviewError(code === 44017
        ? '文件超过 20 MB，无法在线预览，请下载查看。'
        : code === 44001 || code === 40400
          ? '文档不可访问，可能已被删除或不属于当前知识库。'
          : code === 44018 ? failedDocumentHint('PARSING', '未提取到文本')
            : failedDocumentHint('PARSING', error instanceof Error ? error.message : null));
    } finally {
      if (requestId === previewRequestRef.current) setPreviewLoading(false);
    }
  }, [id, previewTarget, previewChunkConfig, previewParseConfig]);

  const previewChunkDraft = previewChunkConfig
    ?? { ...CHUNK_CONFIG_DEFAULTS, strategy: 'inherit' as const };

  const updatePreviewChunkConfig = (value: ChunkConfigValue) => {
    previewRequestRef.current += 1;
    setPreviewLoading(false);
    setPreviewChunkConfig(value);
    setPreviewResult(null);
    setPreviewError(null);
  };

  const updatePreviewParseConfig = (value: ParseConfigValue | null) => {
    previewRequestRef.current += 1;
    setPreviewLoading(false);
    setPreviewParseConfig(value);
    setPreviewResult(null);
    setPreviewError(null);
  };

  const openReindex = (mode: 'vectors' | 'rechunk') => {
    setReindexMode(mode);
    setReindexForce(false);
    setReindexChunkConfig(CHUNK_CONFIG_DEFAULTS);
    setReindexConfirmOverwrite(false);
    setReindexError(null);
  };

  const submitReindex = async () => {
    if (!id || !reindexMode || reindexRunning) return;
    const requestId = ++reindexRequestRef.current;
    const mode = reindexMode;
    setReindexMode(null);
    setReindexRunning(true);
    setReindexResult(null);
    setReindexError(null);
    try {
      const chunkConfig = mode === 'rechunk'
        ? chunkConfigForRequest(reindexChunkConfig) : null;
      const result = await reindexKnowledgeBase(id, mode === 'vectors'
        ? { force: reindexForce }
        : { chunkConfig: chunkConfig ?? undefined,
            confirmOverwrite: reindexConfirmOverwrite });
      if (requestId !== reindexRequestRef.current) return;
      setReindexResult(result);
      void fetchData();
    } catch (error) {
      if (requestId !== reindexRequestRef.current) return;
      console.error('库级重建失败', error);
      const code = businessCode(error);
      setReindexError(code === 44001
        ? '知识库不可访问，请刷新页面核查状态。'
        : code != null
          ? `重建请求被服务端拒绝（错误码 ${code}），请检查配置后重试。`
          : '未收到最终结果，重建可能仍在执行。请刷新核对文档与向量状态，避免立即重复提交；当前无法恢复准确的任务进度。');
      void fetchData();
    } finally {
      if (requestId === reindexRequestRef.current) setReindexRunning(false);
    }
  };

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
            const pct = all > 0 ? Math.min(100, Math.max(0, Math.round((done / all) * 100))) : 0;
            return (
              <div style={{ minWidth: 100 }}>
                <Tag color={st.color} bordered={false}>{st.label}</Tag>
                {all > 0 && <Progress
                  percent={pct}
                  size="small"
                  showInfo={false}
                  strokeColor={token.colorPrimary}
                  style={{ margin: '2px 0' }}
                />}
                <Text type="secondary" style={{ fontSize: 11 }}>
                  {all > 0 ? `${done}/${all} 切片` : '正在向量化，等待进度更新'}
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
        render: (_reason: string | null, record) =>
          record.status === 'FAILED' ? (
            <Tooltip title={record.failedReason || record.errorStage || '暂无详细原因'}>
              <Text type="danger">{failedDocumentHint(record.errorStage, record.failedReason)}</Text>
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
        width: 260,
        fixed: 'right',
        render: (_, record) => (
          <Space size={2}>
            <Button
              type="link"
              size="small"
              onClick={() => navigate(
                `/app/knowledge/documents/${record.docId}/chunks?kbId=${id}`
              )}
            >
              切片
            </Button>
            <Button type="link" size="small" onClick={() => openPreview(record)}>
              切分预览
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
    handleDelete, handleReparse, openPreview,
  ]);

  const modelDisabled = modelReadFailed ||
    (modelInfo?.status !== undefined && modelInfo.status !== 'active');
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
      hint: modelReadFailed
        ? '当前账号无法读取关联模型，请联系管理员核查模型归属或重新建库'
        : modelDisabled ? '模型已停用，检索不可用' : modelHint || '模型信息',
      icon: <ExperimentOutlined />,
      color: modelDisabled ? token.colorError : token.colorPrimary,
      danger: modelDisabled,
    },
    {
      label: '索引健康',
      value: indexHealthLoading
        ? '检查中'
        : indexHealth
          ? `${indexHealth.summary.issueDocuments} 个问题`
          : indexHealthError
            ? '检查失败'
            : '-',
      hint: indexHealth
        ? `失败 ${indexHealth.summary.failedDocuments} 篇 · 缺失向量 ${indexHealth.summary.missingVectors}`
        : indexHealthError
          ? '暂时无法获取索引健康信息'
          : '检查文档、切片与向量状态',
      icon: <DatabaseOutlined />,
      color: indexHealth?.summary.issueDocuments
        ? token.colorWarning
        : token.colorSuccess,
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
      ) : kbUnavailable === 'DISABLED' ? (
        // 停用是我的库、不是「不存在」：所以这里给的是**能直接做掉**的动作，
        // 而不是「回列表页自己去重新启用」——那个按钮当年根本不在这一页。
        <EmptyState
          type="custom"
          title="该知识库已停用"
          description="停用后该库不再参与检索召回，但文档与切片仍完整保留。重新启用后立即恢复召回，无需重建索引。"
          action={
            <Space>
              <Button type="primary" loading={enabling} onClick={() => void enableKb()}>
                重新启用
              </Button>
              <Button onClick={() => navigate('/app/knowledge')}>返回知识库列表</Button>
            </Space>
          }
        />
      ) : kbUnavailable === 'MISSING' ? (
        // 可能是别人（或已删）的库：后端刻意不区分这几种成因，
        // 所以这里也不下断言，只说「不可用」。
        <EmptyState
          type="custom"
          title="知识库不可用"
          description="它可能已被删除，或你没有访问权限。"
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
                        {s.label === '索引健康' && (
                          <Button
                            type="link"
                            size="small"
                            style={{ padding: 0, marginTop: 4 }}
                            onClick={() => setIndexHealthDrawerOpen(true)}
                          >
                            查看详情
                          </Button>
                        )}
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
              <Space wrap>
                <Button
                  onClick={() => {
                    setRetrieveTracePage(1);
                    setRetrieveTraceDrawerOpen(true);
                  }}
                >
                  检索记录
                </Button>

                <Button onClick={openRetrieveConfig}>
                  编辑配置
                </Button>
              </Space>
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
              <Col xs={12} sm={8}>
                <div style={{ background: token.colorFillQuaternary, borderRadius: 8, padding: '10px 12px' }}>
                  <Text type="secondary" style={{ fontSize: 12 }}>单文档上限</Text>
                  <div style={{ fontSize: 17, fontWeight: 600, marginTop: 3 }}>
                    {kbInfo?.maxHitsPerDocument === 0
                      ? '不限'
                      : `${kbInfo?.maxHitsPerDocument ?? 2} 条`}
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
                        kbInfo?.defaultScoreThreshold == null &&
                        kbInfo?.hybridAlpha == null &&
                        kbInfo?.maxHitsPerDocument == null
                          ? 'default'
                          : 'blue'
                      }
                      bordered={false}
                    >
                      {kbInfo?.defaultTopK == null &&
                      kbInfo?.defaultScoreThreshold == null &&
                      kbInfo?.hybridAlpha == null &&
                      kbInfo?.maxHitsPerDocument == null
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
                <Button
                  onClick={() => openReindex('vectors')}
                  disabled={reindexRunning || !kbStats || kbStats.totalDocs === 0}
                >
                  重建向量
                </Button>
                <Button
                  onClick={() => openReindex('rechunk')}
                  disabled={reindexRunning || !kbStats || kbStats.totalDocs === 0}
                >
                  按新策略重切
                </Button>
                <Button
                  icon={<ExperimentOutlined />}
                  onClick={() => navigate(`/app/knowledge/test/${id}`)}
                >
                  检索测试
                </Button>
                <Button onClick={() => navigate(`/app/knowledge/${id}/eval`)}>
                  检索评测
                </Button>
                <Button onClick={() => navigate(`/app/knowledge/${id}/faq`)}>
                  FAQ 管理
                </Button>
                <FileUploader
                  type="file"
                  buttonText="上传文档"
                  silentSuccess
                  onSuccess={(fileInfo) => {
                  setPendingUpload(fileInfo);
                  setMetadataRows([{ key: '', value: '', type: 'string' }]);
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

          {pollWarning && (
            <div role="status" aria-live="polite" style={{ marginBottom: 16 }}>
              <Text type="warning">状态暂时无法更新，已保留上次进度，正在降低查询频率。文档仍可能在处理中。</Text>
              <Button size="small" onClick={() => setPollRefresh((n) => n + 1)}>立即刷新状态</Button>
            </div>
          )}
          {(reindexRunning || reindexError || reindexResult) && (
            <div role="status" aria-live="polite" style={{ marginBottom: 16, padding: 12, background: token.colorFillQuaternary, borderRadius: 8 }}>
              {reindexRunning && <Text>知识库重建正在执行，请保持此页面打开。</Text>}
              {reindexError && <div role="alert"><Text type="warning">{reindexError}</Text>
                <Button size="small" onClick={() => void fetchData()}>刷新核对状态</Button>
              </div>}
              {reindexResult && (
                <>
                  <Text>重建结果：成功 {reindexResult.processed} 篇、处理 {reindexResult.processedChunks} 个切片、跳过 {reindexResult.skipped} 篇、失败 {reindexResult.failed} 篇，耗时 {Math.round(reindexResult.costMs / 1000)} 秒。</Text>
                  {reindexResult.issues.length > 0 && (
                    <ul style={{ margin: '8px 0 0', paddingLeft: 20 }}>
                      {reindexResult.issues.map((issue, index) => (
                        <li key={`${issue.documentId ?? 'kb'}-${index}`}>
                          {issue.documentId ? `文档 ${issue.documentId}` : '知识库'}：
                          {issue.stage === 'FAIL' ? reindexIssueHint(issue) : issue.reason}
                        </li>
                      ))}
                    </ul>
                  )}
                </>
              )}
            </div>
          )}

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
                      <span><Text type="secondary">处理建议：</Text>{failedDocumentHint(record.errorStage, record.failedReason)}</span>
                    </>
                  )}
                  <span><Text type="secondary">docId：</Text>{record.docId}</span>
                </div>
              ),
            }}
          />
        </>
      )}

      
      {/* 检索记录抽屉 */}
      <Drawer
        title="检索记录"
        open={retrieveTraceDrawerOpen}
        onClose={() => setRetrieveTraceDrawerOpen(false)}
        width={900}
        extra={
          <Button
            size="small"
            icon={<ReloadOutlined />}
            loading={retrieveTraceLoading}
            onClick={() => setRetrieveTraceRefresh((n) => n + 1)}
          >
            刷新
          </Button>
        }
      >
        {retrieveTraceLoading && retrieveTraces.length === 0 ? (
          <LoadingState />
        ) : retrieveTraceError ? (
          <ErrorState
            type="network"
            onRetry={() => setRetrieveTraceRefresh((n) => n + 1)}
          />
        ) : (
          <Table
            rowKey="id"
            size="small"
            dataSource={retrieveTraces}
            loading={retrieveTraceLoading}
            scroll={{ x: 1100 }}
            pagination={{
              current: retrieveTracePage,
              pageSize: 20,
              total: retrieveTraceTotal,
              showSizeChanger: false,
              showTotal: (total) => `共 ${total} 条检索记录`,
              onChange: (page) => setRetrieveTracePage(page),
            }}
            expandable={{
              expandedRowRender: (record) => (
                <div style={{ padding: '8px 12px' }}>
                  <div style={{ marginBottom: 8 }}>
                    <Text strong>命中切片 ID</Text>
                    <Text type="secondary" style={{ marginLeft: 8 }}>
                      共 {record.hitChunkIds?.length ?? 0} 个
                    </Text>
                  </div>

                  {record.hitChunkIds?.length ? (
                    <Space wrap size={[6, 6]}>
                      {record.hitChunkIds.map((chunkId) => (
                        <Tag key={chunkId}>{chunkId}</Tag>
                      ))}
                    </Space>
                  ) : (
                    <Text type="secondary">本次没有命中切片</Text>
                  )}
                </div>
              ),
              rowExpandable: (record) =>
                (record.hitChunkIds?.length ?? 0) > 0,
            }}
            columns={[
              {
                title: '时间',
                dataIndex: 'createdAt',
                key: 'createdAt',
                width: 165,
                render: (value: string) =>
                  value ? new Date(value).toLocaleString() : '-',
              },
              {
                title: '查询文本',
                dataIndex: 'queryText',
                key: 'queryText',
                width: 220,
                ellipsis: true,
              },
              {
                title: 'topK',
                dataIndex: 'topK',
                key: 'topK',
                width: 65,
                align: 'center',
              },
              {
                title: '阈值',
                dataIndex: 'minScore',
                key: 'minScore',
                width: 75,
                render: (value: number | null) =>
                  value == null ? '-' : value.toFixed(3),
              },
              {
                title: '命中数',
                dataIndex: 'returnedCount',
                key: 'returnedCount',
                width: 75,
                align: 'center',
              },
              {
                title: '最高分',
                dataIndex: 'top1Score',
                key: 'top1Score',
                width: 80,
                render: (value: number | null) =>
                  value == null ? '-' : value.toFixed(4),
              },
              {
                title: '耗时',
                dataIndex: 'latencyMs',
                key: 'latencyMs',
                width: 80,
                render: (value: number) => `${value} ms`,
              },
              {
                title: '混合权重',
                dataIndex: 'hybridAlpha',
                key: 'hybridAlpha',
                width: 90,
                render: (value: number | null | undefined) =>
                  value == null ? '纯向量' : value.toFixed(2),
              },
              {
                title: '重排',
                dataIndex: 'rerankApplied',
                key: 'rerankApplied',
                width: 100,
                render: (value: boolean | undefined, record) => (
                  <Space size={4}>
                    <Tag color={value ? 'success' : 'default'}>
                      {value ? '已重排' : '未重排'}
                    </Tag>
                    {value && record.rerankMs != null && (
                      <Text type="secondary">
                        {record.rerankMs} ms
                      </Text>
                    )}
                  </Space>
                ),
              },
            ]}
            locale={{
              emptyText: '暂无检索记录',
            }}
          />
        )}
      </Drawer>


      {/* 索引健康详情抽屉：只读展示检查结果和重建建议 */}
      <Drawer
        title="索引健康检查"
        open={indexHealthDrawerOpen}
        onClose={() => setIndexHealthDrawerOpen(false)}
        width={760}
        extra={
          <Button
            size="small"
            icon={<ReloadOutlined />}
            loading={indexHealthLoading}
            onClick={() => setIndexHealthRefresh((n) => n + 1)}
          >
            刷新检查
          </Button>
        }
      >
        {indexHealthLoading && !indexHealth ? (
          <LoadingState />
        ) : indexHealthError && !indexHealth ? (
          <ErrorState
            type="network"
            onRetry={() => setIndexHealthRefresh((n) => n + 1)}
          />
        ) : indexHealth ? (
          <div>
            {/* 知识库基本状态 */}
            <div style={{ marginBottom: 20 }}>
              <Space wrap>
                <Tag color={indexHealth.kbStatus === 'ACTIVE' ? 'success' : 'default'}>
                  {indexHealth.kbStatus}
                </Tag>
                <Tag color="blue">
                  向量维度：{indexHealth.embeddingDim ?? '未知'}
                </Tag>
                <Text type="secondary">
                  知识库 ID：{indexHealth.kbId}
                </Text>
              </Space>

              {indexHealth.libraryIssues.length > 0 && (
                <div style={{ marginTop: 12 }}>
                  <Text type="warning">知识库级问题：</Text>
                  <Space wrap style={{ marginTop: 6 }}>
                    {indexHealth.libraryIssues.map((issue) => (
                      <Tag color="warning" key={issue}>
                        {issue}
                      </Tag>
                    ))}
                  </Space>
                </div>
              )}
            </div>

            {/* 健康汇总 */}
            <Title level={5}>健康情况汇总</Title>

            <Row gutter={[12, 12]} style={{ marginBottom: 24 }}>
              {[
                { label: '文档总数', value: indexHealth.summary.totalDocuments },
                { label: '健康文档', value: indexHealth.summary.healthyDocuments },
                { label: '处理中', value: indexHealth.summary.processingDocuments },
                { label: '失败文档', value: indexHealth.summary.failedDocuments },
                { label: '问题文档', value: indexHealth.summary.issueDocuments },
                { label: '总切片数', value: indexHealth.summary.totalChunks },
                { label: '缺失向量', value: indexHealth.summary.missingVectors },
                { label: '维度不匹配', value: indexHealth.summary.mismatchedVectors },
                { label: '空就绪文档', value: indexHealth.summary.emptyReadyDocuments },
                { label: '切片数不一致', value: indexHealth.summary.countMismatchDocuments },
                { label: '需全量重建', value: indexHealth.summary.fullVectorRebuildDocuments },
              ].map((item) => (
                <Col xs={12} sm={8} key={item.label}>
                  <div
                    style={{
                      padding: 12,
                      borderRadius: 8,
                      background: token.colorFillQuaternary,
                    }}
                  >
                    <Text type="secondary" style={{ fontSize: 12 }}>
                      {item.label}
                    </Text>
                    <div style={{ fontSize: 22, fontWeight: 600, marginTop: 4 }}>
                      {item.value}
                    </div>
                  </div>
                </Col>
              ))}
            </Row>

            {/* 重建建议预览 */}
            <Title level={5}>重建建议</Title>

            <div
              style={{
                padding: 16,
                border: `1px solid ${token.colorBorderSecondary}`,
                borderRadius: 10,
                marginBottom: 24,
              }}
            >
              <Row gutter={[12, 12]}>
                <Col xs={12} sm={6}>
                  <Text type="secondary">建议增量补齐</Text>
                  <div style={{ fontSize: 20, fontWeight: 600 }}>
                    {indexHealth.repairPreview.incrementalVectorDocuments}
                  </div>
                </Col>
                <Col xs={12} sm={6}>
                  <Text type="secondary">暂不可重建</Text>
                  <div style={{ fontSize: 20, fontWeight: 600 }}>
                    {indexHealth.repairPreview.blockedVectorDocuments}
                  </div>
                </Col>
                <Col xs={12} sm={6}>
                  <Text type="secondary">建议全量重建</Text>
                  <div style={{ fontSize: 20, fontWeight: 600 }}>
                    {indexHealth.repairPreview.fullVectorRebuildDocuments}
                  </div>
                </Col>
                <Col xs={12} sm={6}>
                  <Text type="secondary">建议重新解析</Text>
                  <div style={{ fontSize: 20, fontWeight: 600 }}>
                    {indexHealth.repairPreview.reparseDocuments}
                  </div>
                </Col>
              </Row>

              {indexHealth.repairPreview.notes.length > 0 && (
                <div style={{ marginTop: 16 }}>
                  <Text strong>建议说明</Text>
                  <ul style={{ paddingLeft: 20, marginTop: 8 }}>
                    {indexHealth.repairPreview.notes.map((note, index) => (
                      <li key={`${index}-${note}`} style={{ marginBottom: 6 }}>
                        <Text type="secondary">{note}</Text>
                      </li>
                    ))}
                  </ul>
                </div>
              )}

              {indexHealth.repairPreview.requiresOverwriteConfirmation && (
                <div
                  style={{
                    marginTop: 12,
                    padding: 12,
                    background: token.colorWarningBg,
                    borderRadius: 8,
                  }}
                >
                  <Text type="warning">
                    部分建议操作可能覆盖现有切片。进入重建设置后，仍需你明确确认覆盖，系统不会自动执行。
                  </Text>
                </div>
              )}

              <Space wrap style={{ marginTop: 16 }}>
                {(
                  indexHealth.repairPreview.incrementalVectorDocuments > 0 ||
                  indexHealth.repairPreview.fullVectorRebuildDocuments > 0
                ) && (
                  <Button
                    type="primary"
                    disabled={reindexRunning}
                    onClick={() => {
                      setReindexMode('vectors');
                      setReindexForce(
                        indexHealth.repairPreview.fullVectorRebuildDocuments > 0
                      );
                      setReindexChunkConfig(
                        kbInfo?.chunkConfig ?? CHUNK_CONFIG_DEFAULTS
                      );
                      setReindexConfirmOverwrite(false);
                      setReindexError(null);
                      setIndexHealthDrawerOpen(false);
                    }}
                  >
                    打开向量重建设置
                  </Button>
                )}

                {indexHealth.repairPreview.reparseDocuments > 0 && (
                  <Button
                    disabled={reindexRunning}
                    onClick={() => {
                      setReindexMode('rechunk');
                      setReindexForce(false);
                      setReindexChunkConfig(
                        kbInfo?.chunkConfig ?? CHUNK_CONFIG_DEFAULTS
                      );
                      setReindexConfirmOverwrite(false);
                      setReindexError(null);
                      setIndexHealthDrawerOpen(false);
                    }}
                  >
                    打开重新解析设置
                  </Button>
                )}
              </Space>
            </div>

            {/* 问题文档列表 */}
            <Title level={5}>问题文档</Title>

            <Table
              rowKey="documentId"
              size="small"
              dataSource={indexHealth.issuePage.list}
              scroll={{ x: 900 }}
              pagination={{
                current: indexHealth.issuePage.page,
                pageSize: indexHealth.issuePage.pageSize,
                total: indexHealth.issuePage.total,
                showSizeChanger: false,
                onChange: (page) => setIndexHealthPage(page),
                showTotal: (total) => `共 ${total} 篇问题文档`,
              }}
              columns={[
                {
                  title: '文档名称',
                  dataIndex: 'documentName',
                  key: 'documentName',
                  width: 180,
                  ellipsis: true,
                },
                {
                  title: '状态',
                  dataIndex: 'status',
                  key: 'status',
                  width: 100,
                  render: (status: string) => {
                    const config = DOC_STATUS[status] ?? { label: status };
                    return (
                      <Tag color={config.color}>
                        {config.label}
                      </Tag>
                    );
                  },
                },
                {
                  title: '切片数',
                  key: 'chunks',
                  width: 110,
                  render: (_, record) =>
                    `${record.storedChunkCount} / ${record.actualChunkCount}`,
                },
                {
                  title: '缺失向量',
                  dataIndex: 'missingVectors',
                  key: 'missingVectors',
                  width: 90,
                },
                {
                  title: '维度不匹配',
                  dataIndex: 'mismatchedVectors',
                  key: 'mismatchedVectors',
                  width: 100,
                },
                {
                  title: '异常向量',
                  dataIndex: 'malformedVectors',
                  key: 'malformedVectors',
                  width: 90,
                },
                {
                  title: '问题类型',
                  dataIndex: 'issueCodes',
                  key: 'issueCodes',
                  width: 180,
                  render: (codes: string[]) => (
                    <Space wrap size={[4, 4]}>
                      {codes.map((code) => (
                        <Tag key={code} color="warning">
                          {code}
                        </Tag>
                      ))}
                    </Space>
                  ),
                },
                {
                  title: '处理建议',
                  dataIndex: 'suggestions',
                  key: 'suggestions',
                  width: 220,
                  render: (suggestions: string[]) => (
                    <div>
                      {suggestions.map((suggestion, index) => (
                        <div key={`${index}-${suggestion}`}>
                          <Text type="secondary">{suggestion}</Text>
                        </div>
                      ))}
                    </div>
                  ),
                },
              ]}
              locale={{ emptyText: '当前没有发现问题文档' }}
            />
          </div>
        ) : (
          <EmptyState description="暂无索引健康数据" />
        )}
      </Drawer>

      {/* 文档元数据填写弹窗 */}
      <Modal
        title="填写文档元数据"
        open={!!pendingUpload}
        onCancel={() => {
          if (registeringDocument) return;
          setPendingUpload(null);
          setMetadataRows([{ key: '', value: '', type: 'string' }]);
        }}
        onOk={() => void submitDocumentRegistration()}
        confirmLoading={registeringDocument}
        okText="确认登记"
        cancelText="取消"
        destroyOnClose
        width={680}
      >
        <div style={{ marginBottom: 16 }}>
          <Typography.Text type="secondary">
            为文档添加可选的键值元数据。后续检索时可以使用这些条件过滤文档。
            不填写也可以直接确认登记。
          </Typography.Text>
        </div>

        <div style={{ marginBottom: 12 }}>
          <Typography.Text strong>文件：</Typography.Text>
          <Typography.Text>{pendingUpload?.fileName}</Typography.Text>
        </div>

        {metadataRows.map((row, index) => (
          <Row key={index} gutter={8} align="middle" style={{ marginBottom: 10 }}>
            <Col span={7}>
              <Input
                placeholder="键，例如：部门"
                value={row.key}
                onChange={(event) => {
                  const value = event.target.value;
                  setMetadataRows((prev) =>
                    prev.map((item, i) =>
                      i === index ? { ...item, key: value } : item
                    )
                  );
                }}
              />
            </Col>

            <Col span={6}>
              <Select
                style={{ width: '100%' }}
                value={row.type}
                options={[
                  { label: '字符串', value: 'string' },
                  { label: '数字', value: 'number' },
                  { label: '布尔值', value: 'boolean' },
                ]}
                onChange={(value) => {
                  setMetadataRows((prev) =>
                    prev.map((item, i) =>
                      i === index
                        ? {
                            ...item,
                            type: value,
                            value: value === 'boolean' ? 'true' : '',
                          }
                        : item
                    )
                  );
                }}
              />
            </Col>

            <Col span={8}>
              {row.type === 'boolean' ? (
                <Select
                  style={{ width: '100%' }}
                  value={row.value}
                  options={[
                    { label: 'true', value: 'true' },
                    { label: 'false', value: 'false' },
                  ]}
                  onChange={(value) => {
                    setMetadataRows((prev) =>
                      prev.map((item, i) =>
                        i === index ? { ...item, value } : item
                      )
                    );
                  }}
                />
              ) : (
                <Input
                  placeholder="值"
                  value={row.value}
                  onChange={(event) => {
                    const value = event.target.value;
                    setMetadataRows((prev) =>
                      prev.map((item, i) =>
                        i === index ? { ...item, value } : item
                      )
                    );
                  }}
                />
              )}
            </Col>

            <Col span={3}>
              <Button
                danger
                disabled={metadataRows.length === 1}
                onClick={() => {
                  setMetadataRows((prev) =>
                    prev.filter((_, i) => i !== index)
                  );
                }}
              >
                删除
              </Button>
            </Col>
          </Row>
        ))}

        <Button
          type="dashed"
          block
          onClick={() => {
            setMetadataRows((prev) => [
              ...prev,
              { key: '', value: '', type: 'string' },
            ]);
          }}
        >
          + 添加一组元数据
        </Button>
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
              globalDefaults={{ topK: 5, minScore: 0.35, maxHitsPerDocument: 2 }}
              showMaxHits
              showExpandNeighbors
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

      <Modal
        title={reindexMode === 'rechunk' ? '按新策略重切文档' : '重建知识库向量'}
        open={reindexMode !== null}
        onCancel={() => setReindexMode(null)}
        onOk={() => void submitReindex()}
        okText={reindexMode === 'rechunk' || reindexForce ? '确认重建' : '开始补齐'}
        okButtonProps={{
          danger: reindexMode === 'rechunk' || reindexForce,
          disabled: reindexMode === 'rechunk' && readyCount > 0 && !reindexConfirmOverwrite,
        }}
        width={600}
      >
        <div style={{ marginTop: 16 }}>
          <Text>当前知识库共 {kbStats?.totalDocs ?? '-'} 篇文档、{kbStats?.totalChunks ?? '-'} 个切片。</Text>
          {reindexMode === 'vectors' ? (
            <div style={{ marginTop: 16 }}>
              <Checkbox checked={reindexForce} onChange={(event) => setReindexForce(event.target.checked)}>
                全量重建向量
              </Checkbox>
              <Text type="secondary" style={{ display: 'block', marginTop: 8 }}>
                {reindexForce
                  ? '会先清空本库向量，再逐文档重建；失败的文档可能暂时无法被检索。切片正文不会改变。'
                  : '增量补齐：只补缺失或维度不符的向量；已有健康向量与切片正文不会改变。'}
              </Text>
            </div>
          ) : (
            <div style={{ marginTop: 16 }}>
              <Text type="secondary">选择三档中的一种策略，将对本库可处理文档重新解析、切片并写入向量。</Text>
              <div style={{ marginTop: 12 }}>
                <ChunkConfigForm value={reindexChunkConfig} onChange={setReindexChunkConfig} />
              </div>
              {readyCount > 0 && (
                <div style={{ marginTop: 16, padding: 12, background: token.colorErrorBg, borderRadius: 8 }}>
                  <Text type="danger">本库有 {readyCount} 篇已就绪文档。重切会覆盖这些文档的现有切片，手工编辑的内容将丢失。</Text>
                  <div style={{ marginTop: 8 }}>
                    <Checkbox checked={reindexConfirmOverwrite} onChange={(event) => setReindexConfirmOverwrite(event.target.checked)}>
                      我确认覆盖已就绪文档的现有切片
                    </Checkbox>
                  </div>
                </div>
              )}
            </div>
          )}
          <Text type="secondary" style={{ display: 'block', marginTop: 16 }}>
            重建由服务端同步逐文档执行，较大的库可能需要数分钟。若请求超时，结果需核查，避免立即重复提交。
          </Text>
        </div>
      </Modal>

      {/* 只读切分预览：配置只影响本次计算，不保存到文档或知识库。 */}
      <Modal
        title={`切分预览：${previewTarget?.originalName ?? ''}`}
        open={previewTarget !== null}
        onCancel={closePreview}
        width={900}
        footer={[
          <Button key="close" onClick={closePreview}>关闭</Button>,
          <Button key="preview" type="primary" loading={previewLoading} onClick={() => void runPreview()}>
            预览
          </Button>,
        ]}
      >
        <div style={{ maxHeight: '70vh', overflowY: 'auto', paddingRight: 4 }}>
          <Text type="secondary">默认沿用文档的切分与解析配置；这里修改的配置仅用于本次预览。</Text>
          <div role="status" style={{ marginTop: 8 }}>
            <Text type="secondary">切分配置来源：{previewChunkConfig && previewChunkConfig.strategy !== 'inherit'
              ? '本次显式指定' : previewTarget?.chunkConfig ? '文档快照' : kbInfo?.chunkConfig ? '库级默认' : '全局默认'}。
              解析配置来源：{previewParseConfig ? '本次显式指定' : previewTarget?.parseConfig ? '文档快照' : kbInfo?.parseConfig ? '库级默认' : '全局默认（全关）'}。
              优先级：本次显式配置 → 文档快照 → 库级默认 → 全局默认。</Text>
          </div>
          <div style={{ marginTop: 16 }}>
            <ChunkConfigForm
              value={previewChunkDraft}
              onChange={updatePreviewChunkConfig}
              allowInherit
              inheritLabel="沿用文档原配置"
              disabled={previewLoading}
            />
          </div>
          <div style={{ marginTop: 16 }}>
            <Checkbox
              checked={previewParseConfig !== null}
              disabled={previewLoading}
              onChange={(event) => updatePreviewParseConfig(
                event.target.checked ? PARSE_CONFIG_DEFAULTS : null
              )}
            >
              同时指定解析配置（不勾选则沿用文档快照）
            </Checkbox>
            {previewParseConfig && (
              <div style={{ marginTop: 10 }}>
                <ParseConfigForm
                  value={previewParseConfig}
                  onChange={updatePreviewParseConfig}
                  disabled={previewLoading}
                />
              </div>
            )}
          </div>
          {previewError && <div role="alert" style={{ marginTop: 16, color: token.colorError }}>{previewError}</div>}
          {previewResult && (
            <div style={{ marginTop: 20 }}>
              <Text>预计 {previewResult.totalChunks} 个切片，清洗后 {previewResult.totalChars} 字符</Text>
              {previewResult.truncated && (
                <div role="status" style={{ marginTop: 8 }}>
                  <Text type="warning">仅显示前 {previewResult.chunks.length} 块，实际共有 {previewResult.totalChunks} 块。</Text>
                </div>
              )}
              <Table
                style={{ marginTop: 12 }}
                size="small"
                rowKey="chunkOrd"
                dataSource={previewResult.chunks}
                scroll={{ y: 360 }}
                pagination={{ pageSize: 10, showSizeChanger: false }}
                columns={[
                  { title: '#', dataIndex: 'chunkOrd', width: 58 },
                  { title: '页码', width: 75, render: (_, chunk) => chunk.pageStart == null
                    ? '-'
                    : chunk.pageEnd != null && chunk.pageEnd !== chunk.pageStart
                      ? `${chunk.pageStart}-${chunk.pageEnd}` : chunk.pageStart },
                  { title: '块类型', width: 145, render: (_, chunk) => chunk.blockTypes?.join('、') || '-' },
                  { title: '内容摘要', dataIndex: 'content', ellipsis: true,
                    render: (value: string) => <Text title={value}>{value}</Text> },
                  { title: '长度', dataIndex: 'charCount', width: 72 },
                ]}
              />
            </div>
          )}
        </div>
      </Modal>

      {/* 单文档重新解析：可顺带指定切分策略（文档级覆盖） */}
      <Modal
        title={reparseTarget?.status === 'READY' ? '重新解析（重建索引）' : '重新解析'}
        open={reparseTarget !== null}
        onCancel={() => {
          setReparseTarget(null);
          setReparseChunkConfig(null);
          setReparseParseConfig(null);
        }}
        onOk={() => {
          const target = reparseTarget;
          setReparseTarget(null);
          setReparseChunkConfig(null);
          setReparseParseConfig(null);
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
            本次显式配置优先于文档快照；修改库级配置不会自动覆盖存量文档。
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
