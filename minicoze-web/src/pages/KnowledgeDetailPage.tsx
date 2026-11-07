import { useState, useEffect, useCallback, useMemo } from 'react';
import { Typography, Button, Table, Tag, Space, Select, Progress, Tooltip, theme, Modal, InputNumber, Row, Col } from 'antd';
import {
  ArrowLeftOutlined,
  ExperimentOutlined,
  ReloadOutlined,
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
} from '@/api/document';
import FileUploader from '@/components/FileUploader';
import HoverCard from '@/components/cssComponents/HoverCard';
import EmptyState from '@/components/status/EmptyState';
import LoadingState from '@/components/status/LoadingState';
import ErrorState from '@/components/status/ErrorState';
import KbIconView from '@/components/KbIconView';
import { ConfirmDelete } from '@/utils/confirm';

const { Title, Text } = Typography;

/** 与后端 KbVO 对齐（只取本页要用的字段） */
interface KbInfo {
  kbId: string;
  name: string;
  description: string | null;
  embeddingModelId: string | null;
  /**
   * ⚠️ 这是 knowledge_base 表里的**文本字段**，建库时写入、之后不再同步。
   * 它不代表真实生效的模型（真实绑定看 embeddingModelId）。
   * 所以展示时必须用 embeddingModelId 去查模型配置，不能直接显示这个值。
   */
  embeddingModel: string | null;
  embeddingDim: number | null;
  status: string;
  /** ⚠️ 后端仅统计已 READY 的文档 */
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
  createdAt: string;
  /** 最后更新时间 */
  updatedAt?: string | null;
}

/** 与后端 KbStatsVO 对齐 */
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

/** 向量模型配置（GET /models/{id} 的关键字段） */
interface EmbeddingModelInfo {
  id: string;
  name: string;
  modelName: string;
  embeddingDim?: number | null;
  status: string;
}

/** 与后端 DocVO 对齐 */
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
  createdAt: string;
  /** 最后更新时间：解析/切片/向量化推进时刷新 */
  updatedAt?: string | null;
}

/** 索引状态轮询返回（GET /documents/{docId}/index-status） */
interface IndexStatus {
  docId: string;
  status: string;
  failedReason?: string | null;
  errorStage?: string | null;
  progress?: { stage: string; totalChunks: number; embeddedChunks: number };
}

/** 状态筛选选项。走本地过滤，接口的 ?status= 留给文档数超 100 的场景 */
const STATUS_FILTERS = [
  { value: 'ALL', label: '全部状态' },
  { value: 'READY', label: '已就绪' },
  { value: 'PROCESSING', label: '解析中' },
  { value: 'FAILED', label: '失败' },
];

/** 索引状态机文案：把后端 6 态如实翻译，不再把 3 个中间态揉成「解析中」 */
const DOC_STATUS: Record<string, { label: string; color?: string }> = {
  UPLOADED: { label: '待解析' },
  PARSING: { label: '解析中', color: 'processing' },
  CHUNKING: { label: '切片中', color: 'processing' },
  EMBEDDING: { label: '向量化中', color: 'processing' },
  READY: { label: '就绪', color: 'success' },
  FAILED: { label: '失败', color: 'error' },
};

const PROCESSING_STATES = ['UPLOADED', 'PARSING', 'CHUNKING', 'EMBEDDING'];

/** 文档数超过单页上限时提示，避免统计卡片口径失真却没人发现 */
const MAX_DOCS = 100;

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
  /**
   * 44001 = 库不存在 / 已删 / 已停用。
   * 停用是用户自己的操作，不是网络错误，所以单独区分展示，
   * 并提供「去列表页重新启用」的出口。
   */
  const [kbUnavailable, setKbUnavailable] = useState(false);
  const [kbInfo, setKbInfo] = useState<KbInfo | null>(null);
  const [kbStats, setKbStats] = useState<KbStats | null>(null);
  const [modelInfo, setModelInfo] = useState<EmbeddingModelInfo | null>(null);
  const [statusFilter, setStatusFilter] = useState('ALL');
  /** 库级检索配置编辑弹窗 */
  const [retrieveConfigOpen, setRetrieveConfigOpen] = useState(false);
  const [retrieveTopK, setRetrieveTopK] = useState<number>(5);
  const [retrieveThreshold, setRetrieveThreshold] = useState<number>(0.35);
  const [retrieveSaving, setRetrieveSaving] = useState(false);
  const [progressMap, setProgressMap] = useState<Record<string, IndexStatus>>({});
  /** 展开行：文档 ID 集合。重复上传时自动展开对应行，让用户直接看到它的状态 */
  const [expandedRowKeys, setExpandedRowKeys] = useState<React.Key[]>([]);
  /** 批量选择：勾选的文档 ID */
  const [selectedDocIds, setSelectedDocIds] = useState<React.Key[]>([]);

  const fetchData = useCallback(async () => {
    if (!id) return;
    try {
      setLoading(true);
      setLoadFailed(false);
      const [infoRes, docRes] = await Promise.all([
        http.get<KbInfo>(`/knowledge-bases/${id}`),
        http.get<{ list: DocItem[]; total: number }>(`/knowledge-bases/${id}/documents`, {
          // pageSize 取后端上限 100：表格是本地分页，一次取全量，
          // 避免第 21 条以后看不到（后端没有跨页稳定排序保证）
          params: { page: 1, pageSize: MAX_DOCS },
        }),
      ]);
      setKbInfo(infoRes);
      setData(docRes?.list || []);
      setTotal(docRes?.total || 0);

      // 库级统计：单库单请求，不产生 N+1（列表页才需要考虑）。
      // 停用的库仍可查统计（停用不等于删除）。
      try {
        const statsRes = await http.get<KbStats>(`/knowledge-bases/${id}/stats`);
        setKbStats(statsRes);
      } catch (e) {
        console.error('查询知识库统计失败', e);
        setKbStats(null);
      }

      // 向量模型：按 embeddingModelId 查真实配置。
      // 不能用 KbVO.embeddingModel —— 那是建库时写入的文本快照，不跟随模型变更。
      if (infoRes?.embeddingModelId) {
        try {
          const m = await http.get<EmbeddingModelInfo>(`/models/${infoRes.embeddingModelId}`);
          setModelInfo(m);
        } catch (e) {
          // 模型被删/无权限时不让整个页面挂掉，退回显示快照值
          console.error('查询向量模型配置失败', e);
          setModelInfo(null);
        }
      } else {
        setModelInfo(null);
      }
    } catch (error) {
      if (error instanceof ApiError && error.code === 44001) {
        // 库已停用 / 已删：不是错误，是预期的不可读状态，页面会给专门的提示
        console.warn('知识库不可读（已停用或已删除）', error.message);
        setKbUnavailable(true);
      } else {
        console.error('获取知识库详情失败', error);
        setLoadFailed(true);
      }
    } finally {
      setLoading(false);
    }
  }, [id]);

  useEffect(() => {
    void fetchData();
  }, [fetchData]);

  // ---------- 索引进度轮询 ----------

  // 只轮询处于中间态的文档；全部进入 READY/FAILED 就停，避免空转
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

      // 全部终态 → 拉一次列表，把最终切片数/状态刷进来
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

  // ---------- 统计 ----------

  // 优先用后端 stats 端点（真实全量口径）；拉不到时回退到当前已加载的数据。
  const readyCount = kbStats?.readyDocs ?? data.filter((d) => d.status === 'READY').length;
  const failedCount = kbStats?.failedDocs ?? data.filter((d) => d.status === 'FAILED').length;
  const processingCount = kbStats?.processingDocs ?? data.filter((d) => PROCESSING_STATES.includes(d.status)).length;
  const totalDocs = kbStats?.totalDocs ?? total;
  const hasFailed = failedCount > 0;
  const truncated = !kbStats && total > data.length;

  // ---------- 筛选 ----------

  const filtered = useMemo(() => {
    if (statusFilter === 'ALL') return data;
    if (statusFilter === 'PROCESSING') return data.filter((d) => PROCESSING_STATES.includes(d.status));
    return data.filter((d) => d.status === statusFilter);
  }, [data, statusFilter]);

  // ---------- 操作 ----------

  /**
   * 删除单个文档：先拉影响预览，把「会连带清掉多少切片/向量、是否被 Agent 依赖」
   * 写进确认弹窗，而不是一句笼统的「不可恢复」。
   *
   * 预览拉不到时回退到通用文案，不阻断删除。
   */
  const handleDelete = useCallback(
    async (docId: string) => {
      let content = '删除后，该文档及所有相关的切片将被永久移除，确定要继续吗？';
      try {
        const impact: DocumentImpact = await getDocumentImpact(docId);
        const parts: string[] = [];
        if (impact.chunkCount > 0) {
          parts.push(`${impact.chunkCount} 个切片与 ${impact.vectorCount} 个向量`);
        }
        let text = `将删除文档《${impact.documentName}》`;
        if (parts.length > 0) {
          text += `，同时移除 ${parts.join('、')}`;
        }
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
            // 错误文案由 request 拦截器统一提示
          }
        },
        '确认删除该文档？',
        content
      );
    },
    [fetchData]
  );

  // ---------- 批量操作 ----------

  /** 勾选的文档中，有多少是失败态（只有失败态能重新解析） */
  const selectedFailedCount = useMemo(
    () => data.filter((d) => selectedDocIds.includes(d.docId) && d.status === 'FAILED').length,
    [data, selectedDocIds]
  );
  const selectedCount = selectedDocIds.length;
  /** 只有全部选中项都是失败态才能批量重解析；否则会有一堆 44002 的无效请求 */
  const canBatchReparse = selectedCount > 0 && selectedFailedCount === selectedCount;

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

  const handleBatchReparse = useCallback(async () => {
    if (selectedCount === 0) return;
    try {
      const res = await batchReparseDocuments(id as string, selectedDocIds.map(String));
      if (res.failed > 0) {
        message.warning(`批量重解析完成：${res.succeeded} 成功，${res.failed} 失败`);
      } else {
        message.success('批量重解析成功');
      }
      setSelectedDocIds([]);
      void fetchData();
    } catch (error) {
      console.error('批量重解析失败', error);
    }
  }, [id, selectedCount, selectedDocIds, fetchData]);

  // ---------- 库级检索配置 ----------

  /** 打开编辑弹窗：预填当前生效值（库级为 null 时展示全局默认） */
  const openRetrieveConfig = useCallback(() => {
    if (!kbInfo) return;
    setRetrieveTopK(kbInfo.defaultTopK ?? kbInfo.effectiveTopK ?? 5);
    setRetrieveThreshold(
      kbInfo.defaultScoreThreshold ?? kbInfo.effectiveMinScore ?? 0.35
    );
    setRetrieveConfigOpen(true);
  }, [kbInfo]);

  /**
   * 保存库级检索配置。
   *
   * ⚠️ 独立端点：这里 topK/scoreThreshold 传 null 的语义是「清空、恢复继承全局」，
   * 与普通更新接口的「null = 不改」不同。
   */
  const saveRetrieveConfig = useCallback(async () => {
    if (!kbInfo) return;
    try {
      setRetrieveSaving(true);
      await http.put(`/knowledge-bases/${kbInfo.kbId}/retrieve-config`, {
        topK: retrieveTopK,
        scoreThreshold: retrieveThreshold,
      });
      message.success('检索配置已保存');
      setRetrieveConfigOpen(false);
      void fetchData();
    } catch (error) {
      console.error('保存检索配置失败', error);
    } finally {
      setRetrieveSaving(false);
    }
  }, [kbInfo, retrieveTopK, retrieveThreshold, fetchData]);

  // 2.16 失败重解析：只有 FAILED 能调，是失败文档唯一的出口，之前界面上没有入口
  const handleReparse = useCallback(
    async (docId: string) => {
      try {
        await http.post(`/documents/${docId}/reparse`);
        message.success('已提交重新解析');
        void fetchData();
      } catch (error) {
        console.error('重新解析失败', error);
      }
    },
    [fetchData]
  );

  // ---------- 表格列 ----------

  const columns: ColumnsType<DocItem> = useMemo(() => {
    const cols: ColumnsType<DocItem> = [
      {
        title: '文档名称',
        dataIndex: 'originalName',
        key: 'originalName',
        ellipsis: true,
        // 名称用真实 <Link>：与知识库列表页一致，键盘可达、可右键新标签打开，
        // 且直接抵达「这份文档的切片」，不必先点操作列
        render: (name: string, record) => (
          <Link
            to={`/app/knowledge/documents/${record.docId}/chunks?kbId=${id}`}
            title={name}
          >
            {name}
          </Link>
        ),
      },
      {
        title: '格式',
        dataIndex: 'fileType',
        key: 'fileType',
        width: 88,
        render: (type: string) => <Tag>{type ? type.toUpperCase() : '未知'}</Tag>,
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
        width: 150,
        render: (_: unknown, record) => {
          const st = DOC_STATUS[record.status] || { label: record.status };
          const prog = progressMap[record.docId]?.progress;
          if (record.status === 'EMBEDDING') {
            const done = prog?.embeddedChunks ?? 0;
            const all = prog?.totalChunks ?? 0;
            const pct = all > 0 ? Math.round((done / all) * 100) : 0;
            return (
              <div>
                <Tag color={st.color} style={{ marginBottom: 4 }}>
                  {st.label}
                </Tag>
                <Progress
                  percent={pct}
                  size="small"
                  showInfo={false}
                  strokeColor={token.colorPrimary}
                />
                <Text type="secondary" style={{ fontSize: 12, fontVariantNumeric: 'tabular-nums' }}>
                  {done}/{all || '?'} 切片
                </Text>
              </div>
            );
          }
          return <Tag color={st.color}>{st.label}</Tag>;
        },
      },
      {
        title: '切片数',
        dataIndex: 'totalChunks',
        key: 'totalChunks',
        width: 88,
        render: (n: number) => <span style={{ fontVariantNumeric: 'tabular-nums' }}>{n ?? 0}</span>,
      },
    ];

    // 「失败原因」列只在真有失败文档时出现：常驻会白占 200px，多数单元格是 '-'
    if (hasFailed) {
      cols.push({
        title: '失败原因',
        dataIndex: 'failedReason',
        key: 'failedReason',
        width: 200,
        ellipsis: true,
        render: (reason: string | null, record) =>
          record.status === 'FAILED' ? (
            <Tooltip title={`${record.errorStage || ''} ${reason || ''}`.trim()}>
              <Text type="danger">{reason || record.errorStage || '未知'}</Text>
            </Tooltip>
          ) : (
            '-'
          ),
      });
    }

    cols.push(
      {
        title: '上传时间',
        dataIndex: 'createdAt',
        key: 'createdAt',
        width: 150,
        render: formatDate,
      },
      {
        title: '最后处理',
        dataIndex: 'updatedAt',
        key: 'updatedAt',
        width: 150,
        render: (iso?: string | null) => formatDate(iso),
      },
      {
        // 规范：操作列固定最右
        title: '操作',
        key: 'action',
        width: 200,
        fixed: 'right',
        render: (_, record) => (
          <Space size={4}>
            <Button
              type="link"
              size="small"
              onClick={() =>
                navigate(
                  `/app/knowledge/documents/${record.docId}/chunks?kbId=${id}`
                )
              }
            >
              查看切片
            </Button>
            {record.status === 'FAILED' && (
              <Button type="link" size="small" onClick={() => void handleReparse(record.docId)}>
                重新解析
              </Button>
            )}
            <Button type="link" size="small" danger onClick={() => handleDelete(record.docId)}>
              删除
            </Button>
          </Space>
        ),
      }
    );

    return cols;
  }, [
    hasFailed,
    progressMap,
    token.colorPrimary,
    navigate,
    id,
    handleDelete,
    handleReparse,
  ]);

  // ---------- 渲染 ----------

  // 向量模型：真实生效的模型来自 modelInfo（按 embeddingModelId 查）。
  // modelInfo 为空时退回 KbVO 的文本快照，并标注「未核验」。
  const modelDisabled = modelInfo?.status !== undefined && modelInfo.status !== 'active';
  const modelLabel = modelInfo
    ? modelInfo.name
    : kbInfo?.embeddingModel || '未记录';
  // ⚠️ 维度必须以「库实际使用的」为准（kbInfo.embeddingDim），不能用模型的默认维度：
  //    建库时可以在模型支持的档位里换维度，模型的默认维度不等于库的真实维度。
  //    两者不一致时把模型默认维度作为补充说明，避免用户以为库用了模型默认维度。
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

  const stats: { label: string; value: string; hint?: string; danger?: boolean }[] = [
    {
      label: '文档总数',
      value: String(totalDocs),
      hint: truncated ? `当前加载 ${data.length} 条` : processingCount > 0 ? `${processingCount} 个处理中` : undefined,
    },
    {
      label: '已就绪',
      value: `${readyCount}/${totalDocs}`,
      hint: failedCount > 0 ? `${failedCount} 个失败` : '仅统计 READY',
      danger: failedCount > 0,
    },
    {
      label: '切片 / 向量',
      value: `${kbStats?.totalChunks ?? 0} / ${kbStats?.totalVectors ?? 0}`,
      hint: kbStats
        ? `${kbStats.enabledChunks} 个启用 · ${kbStats.totalChunkChars} 字符`
        : undefined,
    },
    {
      label: '向量模型',
      value: modelLabel,
      hint: modelDisabled ? '模型已停用，检索不可用' : modelHint,
      danger: modelDisabled,
    },
    {
      label: '创建时间',
      value: kbInfo?.createdAt ? formatDate(kbInfo.createdAt).slice(0, 10) : '-',
      hint: kbInfo?.updatedAt ? `更新于 ${formatDate(kbInfo.updatedAt)}` : undefined,
    },
  ];

  return (
    <div>
      {/* 头部：返回 + 图标 + 标题 + 状态 */}
      <div style={{ display: 'flex', alignItems: 'center', gap: 8, marginBottom: 16 }}>
        <Button
          type="text"
          icon={<ArrowLeftOutlined />}
          onClick={() => navigate('/app/knowledge')}
          aria-label="返回知识库列表"
        />
        {kbInfo && (
          <KbIconView
            iconType={kbInfo.iconType}
            iconValue={kbInfo.iconValue}
            size={24}
            muted={kbInfo.status !== 'ACTIVE'}
          />
        )}
        <Title level={2} style={{ margin: 0 }}>
          {kbInfo?.name || '知识库详情'}
        </Title>
        {kbInfo?.status && (
          <Tag color={kbInfo.status === 'ACTIVE' ? 'success' : undefined}>
            {kbInfo.status === 'ACTIVE' ? '启用' : '停用'}
          </Tag>
        )}
      </div>
      <Text type="secondary" style={{ display: 'block', marginBottom: 24 }}>
        {kbInfo?.description || '暂无描述'}
      </Text>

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
          {/* 统计卡片条：把「总数」和「只算 READY 的就绪数」并排摆出来 */}
          <Rowish>
            {stats.map((s) => (
              <div key={s.label} style={{ flex: '1 1 200px', minWidth: 180 }}>
                <HoverCard bodyStyle={{ padding: '20px 16px', justifyContent: 'flex-start' }}>
                  <div style={{ textAlign: 'left' }}>
                    <div style={{ fontSize: 13, color: token.colorTextTertiary, marginBottom: 8 }}>
                      {s.label}
                    </div>
                    <div
                      style={{
                        fontSize: 24,
                        fontWeight: 500,
                        color: s.danger ? token.colorError : token.colorText,
                        lineHeight: '32px',
                        overflow: 'hidden',
                        textOverflow: 'ellipsis',
                        whiteSpace: 'nowrap',
                      }}
                      title={s.value}
                    >
                      {s.value}
                    </div>
                    <div
                      style={{
                        fontSize: 12,
                        color: s.danger ? token.colorError : token.colorTextTertiary,
                        marginTop: 6,
                        height: 18,
                      }}
                    >
                      {s.hint}
                    </div>
                  </div>
                </HoverCard>
              </div>
            ))}
          </Rowish>

          {/* 检索配置：展示生效值与来源，并提供编辑入口 */}
          <div
            style={{
              margin: '24px 0 16px',
              padding: '16px 20px',
              background: token.colorBgContainer,
              border: `1px solid ${token.colorBorderSecondary}`,
              borderRadius: token.borderRadiusLG,
            }}
          >
            <div
              style={{
                display: 'flex',
                alignItems: 'center',
                justifyContent: 'space-between',
                gap: 12,
                flexWrap: 'wrap',
              }}
            >
              <div>
                <div style={{ fontSize: 14, fontWeight: 500, color: token.colorText }}>
                  检索配置
                </div>
                <div style={{ fontSize: 12, color: token.colorTextTertiary, marginTop: 4 }}>
                  召回 {kbInfo?.effectiveTopK ?? 5} 条 · 分数阈值{' '}
                  {kbInfo?.effectiveMinScore ?? 0.35}
                  {kbInfo?.defaultTopK === null || kbInfo?.defaultTopK === undefined
                    ? '（继承全局默认）'
                    : '（本库自定义）'}
                </div>
              </div>
              <Button aria-label="edit-retrieve-config" onClick={openRetrieveConfig}>
                编辑
              </Button>
            </div>
            <div style={{ fontSize: 12, color: token.colorTextTertiary, marginTop: 12 }}>
              优先级：请求参数 &gt; Agent 绑定时的设置 &gt; 本库配置 &gt; 全局默认
            </div>
          </div>

          {/* 工具栏：筛选 + 刷新 + 次要操作 + 唯一主按钮 */}
          <div
            style={{
              display: 'flex',
              alignItems: 'center',
              gap: 12,
              margin: '24px 0 16px',
              flexWrap: 'wrap',
            }}
          >
            <Select
              value={statusFilter}
              onChange={setStatusFilter}
              options={STATUS_FILTERS}
              style={{ width: 140 }}
            />
            <Tooltip title="刷新列表">
              <Button
                type="text"
                icon={<ReloadOutlined spin={loading} />}
                onClick={() => void fetchData()}
                aria-label="刷新列表"
              />
            </Tooltip>
            <div style={{ marginLeft: 'auto', display: 'flex', gap: 12 }}>
              <Button
                type="default"
                icon={<ExperimentOutlined />}
                onClick={() => navigate(`/app/knowledge/test/${id}`)}
              >
                检索测试
              </Button>
              <FileUploader
                type="file"
                buttonText="上传文档"
                // 这里只关心「文档有没有登记进库」，上传到 OSS 这一步不必单独报喜，
                // 避免一次上传弹两条 toast
                silentSuccess
                onSuccess={async (fileInfo) => {
                  try {
                    // ⚠️ silent: true —— 不让拦截器自动弹错误提示。
                    //    44005（文档重复）不是失败：文档确实已在库里且是可用的，
                    //    由这里按业务码给出准确反馈（并能拿到原 docId 定位到它）。
                    //    若不静默，拦截器会先弹一个红色「文档已存在」，
                    //    这里再弹一次蓝色提示，用户会看到两个互相矛盾的 toast。
                    const res = await http.post<{ docId?: string; doc?: { docId: string } }>(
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
                      // 登记后立刻拉一次，让进度条马上出现在表格里（轮询会接手后续刷新）
                      window.setTimeout(() => void fetchData(), 800);
                    }
                  } catch (error) {
                    if (error instanceof ApiError && error.code === 44005) {
                      // 同库同 file_hash 重复：原文档仍在，直接定位到它。
                      // ApiError.data 带着后端返回的 DocVO（含 docId）。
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
                        // 展开这一行，让用户直接看到它当前的状态与切片数
                        setExpandedRowKeys((prev) =>
                          prev.includes(dupDocId) ? prev : [...prev, dupDocId]
                        );
                      }
                      return;
                    }
                    // 其它业务错误码（44012 格式不支持 / 44011 文件过大 / 44014 文件为空）
                    // 改为 silent 后拦截器不再提示，这里补上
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
            </div>
          </div>

          {/* 批量工具条：只在有勾选时出现，避免常驻占位 */}
          {selectedCount > 0 && (
            <div
              style={{
                display: 'flex',
                alignItems: 'center',
                gap: 12,
                marginBottom: 16,
                padding: '8px 12px',
                background: token.colorFillQuaternary,
                borderRadius: 6,
                flexWrap: 'wrap',
              }}
            >
              <Text style={{ fontSize: 13 }}>已选 {selectedCount} 项</Text>
              <Tooltip
                title={
                  canBatchReparse
                    ? undefined
                    : '仅失败文档可重新解析，请只勾选解析失败的文档'
                }
              >
                <span>
                  <Button size="small" disabled={!canBatchReparse} onClick={() => void handleBatchReparse()}>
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
            dataSource={filtered}
            rowKey="docId"
            loading={loading}
            rowSelection={{
              selectedRowKeys: selectedDocIds,
              onChange: setSelectedDocIds,
            }}
            scroll={{ x: 'max-content' }}
            pagination={{
              pageSize: 10,
              showSizeChanger: false,
              showTotal: (t) => `共 ${t} 条`,
            }}
            locale={{
              // 规范禁止使用 Table 默认空态
              emptyText:
                statusFilter === 'ALL' ? (
                  <EmptyState
                    type="upload"
                    action={
                      <Text type="secondary" style={{ fontSize: 13 }}>
                        用右上角「上传文档」把 PDF / DOCX / Markdown / TXT 加进来
                      </Text>
                    }
                  />
                ) : (
                  <EmptyState type="search" description="当前筛选条件下没有文档" />
                ),
            }}
            expandable={{
              expandedRowKeys,
              onExpandedRowsChange: (keys) =>
                setExpandedRowKeys(keys as React.Key[]),
              expandedRowRender: (record) => (
                <div style={{ display: 'flex', gap: 32, flexWrap: 'wrap', fontSize: 13 }}>
                  <span>
                    <Text type="secondary">PDF 页数：</Text>
                    {record.pageCount ?? '-'}
                  </span>
                  <span>
                    <Text type="secondary">解析字符数：</Text>
                    {record.parsedChars ?? '-'}
                  </span>
                  <span>
                    <Text type="secondary">切片总字符数：</Text>
                    {record.totalChars ?? '-'}
                  </span>
                  {record.status === 'FAILED' && (
                    <>
                      <span>
                        <Text type="secondary">失败阶段：</Text>
                        {record.errorStage || '-'}
                      </span>
                      <span>
                        <Text type="secondary">失败原因：</Text>
                        {record.failedReason || '-'}
                      </span>
                    </>
                  )}
                  <span>
                    <Text type="secondary">docId：</Text>
                    {record.docId}
                  </span>
                </div>
              ),
            }}
          />
        </>
      )}

      {/* 库级检索配置编辑弹窗 */}
      <Modal
        title="编辑检索配置"
        open={retrieveConfigOpen}
        onCancel={() => setRetrieveConfigOpen(false)}
        onOk={() => void saveRetrieveConfig()}
        confirmLoading={retrieveSaving}
        okText="保存"
        cancelText="取消"
        okButtonProps={{ 'aria-label': 'save-retrieve-config' }}
        width={520}
      >
        <Row gutter={12} style={{ marginTop: 20 }}>
          <Col span={12}>
            <div style={{ fontSize: 13, color: token.colorTextTertiary, marginBottom: 8 }}>
              召回数量
            </div>
            <InputNumber
              min={1}
              max={20}
              step={1}
              value={retrieveTopK}
              onChange={(v) => setRetrieveTopK(v ?? 5)}
              style={{ width: '100%' }}
            />
          </Col>
          <Col span={12}>
            <div style={{ fontSize: 13, color: token.colorTextTertiary, marginBottom: 8 }}>
              分数阈值
            </div>
            <InputNumber
              min={0}
              max={1}
              step={0.05}
              value={retrieveThreshold}
              onChange={(v) => setRetrieveThreshold(v ?? 0.35)}
              style={{ width: '100%' }}
            />
          </Col>
        </Row>
        <Text type="secondary" style={{ fontSize: 12, display: 'block', marginTop: 12 }}>
          改动立即生效，不需要重新索引文档。Agent 绑定时设置的参数会覆盖这里的值。
        </Text>
      </Modal>
    </div>
  );
}

/** 统计卡片条：用 flex 而非 Row，避免 4 张卡在窄屏被 gutter 挤成 2×2 的突兀断行 */
function Rowish({ children }: { children: React.ReactNode }) {
  return <div style={{ display: 'flex', gap: 16, flexWrap: 'wrap' }}>{children}</div>;
}

export default KnowledgeDetailPage;
