import { useState, useEffect, useCallback, useMemo } from 'react';
import {
  Typography, Button, Table, Tag, Space, Select, Progress, Tooltip,
  theme, Modal, InputNumber, Row, Col, Input,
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
} from '@/api/document';
import FileUploader from '@/components/FileUploader';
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

const PROCESSING_STATES = ['UPLOADED', 'PARSING', 'CHUNKING', 'EMBEDDING'];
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
  const [kbUnavailable, setKbUnavailable] = useState(false);
  const [kbInfo, setKbInfo] = useState<KbInfo | null>(null);
  const [kbStats, setKbStats] = useState<KbStats | null>(null);
  const [modelInfo, setModelInfo] = useState<EmbeddingModelInfo | null>(null);
  const [statusFilter, setStatusFilter] = useState('ALL');
  const [keyword, setKeyword] = useState('');
  const [retrieveConfigOpen, setRetrieveConfigOpen] = useState(false);
  const [retrieveTopK, setRetrieveTopK] = useState(5);
  const [retrieveThreshold, setRetrieveThreshold] = useState(0.35);
  const [retrieveSaving, setRetrieveSaving] = useState(false);
  const [progressMap, setProgressMap] = useState<Record<string, IndexStatus>>({});
  const [expandedRowKeys, setExpandedRowKeys] = useState<React.Key[]>([]);
  const [selectedDocIds, setSelectedDocIds] = useState<React.Key[]>([]);

  const fetchData = useCallback(async () => {
    if (!id) return;
    try {
      setLoading(true);
      setLoadFailed(false);
      const [infoRes, docRes] = await Promise.all([
        http.get<KbInfo>(`/knowledge-bases/${id}`),
        http.get<{ list: DocItem[]; total: number }>(
          `/knowledge-bases/${id}/documents`,
          { params: { page: 1, pageSize: MAX_DOCS } }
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
  }, [id]);

  useEffect(() => {
    void fetchData();
  }, [fetchData]);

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
  const totalDocs = kbStats?.totalDocs ?? total;
  const hasFailed = failedCount > 0;
  const truncated = !kbStats && total > data.length;

  const filtered = useMemo(() => {
    let result = data;

    if (statusFilter === 'PROCESSING') {
      result = result.filter((d) => PROCESSING_STATES.includes(d.status));
    } else if (statusFilter !== 'ALL') {
      result = result.filter((d) => d.status === statusFilter);
    }

    const normalizedKeyword = keyword.trim().toLowerCase();
    if (normalizedKeyword) {
      result = result.filter((d) =>
        d.originalName.toLowerCase().includes(normalizedKeyword)
      );
    }

    return result;
  }, [data, statusFilter, keyword]);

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

  const selectedFailedCount = useMemo(
    () => data.filter(
      (d) => selectedDocIds.includes(d.docId) && d.status === 'FAILED'
    ).length,
    [data, selectedDocIds]
  );

  const selectedCount = selectedDocIds.length;
  const canBatchReparse =
    selectedCount > 0 && selectedFailedCount === selectedCount;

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

  const openRetrieveConfig = useCallback(() => {
    if (!kbInfo) return;
    setRetrieveTopK(kbInfo.defaultTopK ?? kbInfo.effectiveTopK ?? 5);
    setRetrieveThreshold(
      kbInfo.defaultScoreThreshold ?? kbInfo.effectiveMinScore ?? 0.35
    );
    setRetrieveConfigOpen(true);
  }, [kbInfo]);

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

  const handleReparse = useCallback(async (docId: string) => {
    try {
      await http.post(`/documents/${docId}/reparse`);
      message.success('已提交重新解析');
      void fetchData();
    } catch (error) {
      console.error('重新解析失败', error);
    }
  }, [fetchData]);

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
            <Button
              type="link"
              size="small"
              onClick={() => navigate(
                `/app/knowledge/documents/${record.docId}/chunks?kbId=${id}`
              )}
            >
              切片
            </Button>
            {record.status === 'FAILED' && (
              <Button
                type="link"
                size="small"
                onClick={() => void handleReparse(record.docId)}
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
    handleDelete, handleReparse,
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
      value: String(totalDocs),
      hint: truncated
        ? `当前加载 ${data.length} 条`
        : processingCount > 0
          ? `${processingCount} 个处理中`
          : '知识库内全部文档',
      icon: <FileTextOutlined />,
      color: token.colorPrimary,
    },
    {
      label: '已就绪',
      value: `${readyCount}/${totalDocs}`,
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
                当前显示 {filtered.length} 条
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
                    : '仅失败文档可重新解析，请只勾选解析失败的文档'
                }
              >
                <span>
                  <Button
                    size="small"
                    disabled={!canBatchReparse}
                    onClick={() => void handleBatchReparse()}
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
            dataSource={filtered}
            rowKey="docId"
            loading={loading}
            rowSelection={{
              selectedRowKeys: selectedDocIds,
              onChange: setSelectedDocIds,
            }}
            scroll={{ x: 'max-content' }}
            size="middle"
            pagination={{
              pageSize: 10,
              showSizeChanger: false,
              showTotal: (t) => `共 ${t} 条`,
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
      >
        <div style={{ marginTop: 20 }}>
          <Text type="secondary" style={{ fontSize: 12 }}>
            修改后立即生效，无需重新索引文档
          </Text>
          <Row gutter={16} style={{ marginTop: 18 }}>
            <Col span={12}>
              <div style={{ fontSize: 13, fontWeight: 500, marginBottom: 8 }}>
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
              <Text type="secondary" style={{ display: 'block', fontSize: 11, marginTop: 6 }}>
                每次检索最多返回的切片数量
              </Text>
            </Col>
            <Col span={12}>
              <div style={{ fontSize: 13, fontWeight: 500, marginBottom: 8 }}>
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
              <Text type="secondary" style={{ display: 'block', fontSize: 11, marginTop: 6 }}>
                低于该相似度的结果将被过滤
              </Text>
            </Col>
          </Row>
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
    </div>
  );
}

export default KnowledgeDetailPage;
