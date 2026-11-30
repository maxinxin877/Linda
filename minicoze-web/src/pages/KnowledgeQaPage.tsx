import { useCallback, useEffect, useMemo, useState } from 'react';
import {
  Alert,
  Button,
  Card,
  Form,
  Input,
  Modal,
  Select,
  Space,
  Switch,
  Table,
  Tag,
  Tooltip,
  Typography,
  theme,
} from 'antd';
import {
  ArrowLeftOutlined,
  CheckCircleOutlined,
  DeleteOutlined,
  EditOutlined,
  PlusOutlined,
  ReloadOutlined,
  SyncOutlined,
} from '@ant-design/icons';
import type { ColumnsType } from 'antd/es/table';
import { useNavigate, useParams } from 'react-router-dom';
import {
  createKnowledgeQaPair,
  deleteKnowledgeQaPair,
  getKnowledgeQaPairs,
  revectorizeKnowledgeQaPairs,
  setKnowledgeQaPairEnabled,
  updateKnowledgeQaPair,
  type QaPairPayload,
  type QaPairVO,
} from '@/api/knowledgeQa';
import { businessCode, classifyUnavailableKb, getKnowledgeBase } from '@/api/knowledge';
import { http } from '@/utils/request';
import { message } from '@/utils/message';
import LoadingState from '@/components/status/LoadingState';
import EmptyState from '@/components/status/EmptyState';
import ErrorState from '@/components/status/ErrorState';

const { Title, Text, Paragraph } = Typography;
const { TextArea } = Input;

interface DocumentOption {
  docId: string;
  originalName: string;
  status: string;
}

interface QaFormValues {
  question: string;
  answer: string;
  documentId?: string;
}

function formatDate(value?: string | null): string {
  if (!value) return '—';
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return value;
  return new Intl.DateTimeFormat('zh-CN', {
    year: 'numeric', month: '2-digit', day: '2-digit',
    hour: '2-digit', minute: '2-digit',
  }).format(date);
}

export default function KnowledgeQaPage() {
  const { id } = useParams<{ id: string }>();
  const navigate = useNavigate();
  const { token } = theme.useToken();
  const [form] = Form.useForm<QaFormValues>();
  const [items, setItems] = useState<QaPairVO[]>([]);
  const [documents, setDocuments] = useState<DocumentOption[]>([]);
  const [kbName, setKbName] = useState('');
  const [loading, setLoading] = useState(true);
  const [loadError, setLoadError] = useState(false);
  const [unavailable, setUnavailable] = useState<'DISABLED' | 'MISSING' | null>(null);
  const [keyword, setKeyword] = useState('');
  const [statusFilter, setStatusFilter] = useState<'ALL' | 'ENABLED' | 'DISABLED'>('ALL');
  const [vectorFilter, setVectorFilter] = useState<'ALL' | 'PENDING' | 'READY'>('ALL');
  const [modalOpen, setModalOpen] = useState(false);
  const [editing, setEditing] = useState<QaPairVO | null>(null);
  const [saving, setSaving] = useState(false);
  const [busyQaId, setBusyQaId] = useState<string | null>(null);
  const [revectorizing, setRevectorizing] = useState(false);
  const [refreshKey, setRefreshKey] = useState(0);

  const fetchData = useCallback(async () => {
    if (!id) return;
    setLoading(true);
    setLoadError(false);
    setUnavailable(null);
    const [kbResult, qaResult, docResult] = await Promise.allSettled([
      getKnowledgeBase(id, { silent: true }),
      getKnowledgeQaPairs(id, { silent: true }),
      http.get<{ list: DocumentOption[]; total: number }>(`/knowledge-bases/${id}/documents`, {
        silent: true,
        params: { page: 1, pageSize: 100 },
      }),
    ]);

    if (kbResult.status === 'rejected') {
      const code = businessCode(kbResult.reason);
      if (code === 44001) {
        const kind = await classifyUnavailableKb(id);
        setUnavailable(kind);
      } else {
        setLoadError(true);
      }
      setLoading(false);
      return;
    }

    setKbName(kbResult.value.name || '知识库');
    if (qaResult.status === 'fulfilled') {
      setItems(Array.isArray(qaResult.value) ? qaResult.value : []);
    } else {
      const code = businessCode(qaResult.reason);
      if (code === 44001) {
        const kind = await classifyUnavailableKb(id);
        setUnavailable(kind);
      } else {
        console.error('FAQ 列表加载失败', qaResult.reason);
        setLoadError(true);
      }
    }
    if (docResult.status === 'fulfilled') {
      setDocuments(docResult.value?.list || []);
    } else {
      // 文档关联是可选能力；文档列表失败不阻断问答管理。
      console.warn('关联文档列表加载失败', docResult.reason);
      setDocuments([]);
    }
    setLoading(false);
  }, [id]);

  useEffect(() => {
    void fetchData();
  }, [fetchData, refreshKey]);

  const openCreate = () => {
    setEditing(null);
    form.resetFields();
    setModalOpen(true);
  };

  const openEdit = (record: QaPairVO) => {
    setEditing(record);
    form.setFieldsValue({
      question: record.question,
      answer: record.answer,
      documentId: record.documentId || undefined,
    });
    setModalOpen(true);
  };

  const submitForm = async () => {
    if (!id || saving) return;
    const values = await form.validateFields();
    const body: QaPairPayload = {
      question: values.question.trim(),
      answer: values.answer.trim(),
      ...(editing ? { documentId: values.documentId || null } : (values.documentId ? { documentId: values.documentId } : {})),
    };
    setSaving(true);
    try {
      if (editing) {
        await updateKnowledgeQaPair(id, editing.qaId, body);
        message.success(body.question === editing.question
          ? '问答已更新，答案修改不会触发向量重算'
          : '问答已更新，问题变化后将重新计算向量');
      } else {
        await createKnowledgeQaPair(id, body);
        message.success('问答已创建');
      }
      setModalOpen(false);
      await fetchData();
    } catch (error) {
      const code = businessCode(error);
      if (code === 40000) message.error('问题或答案不符合长度要求，或问题已存在（同库内忽略大小写）');
      else if (code === 44001) message.error('知识库不可用 / 可能已被删除，或你没有访问权限');
      else message.error(editing ? '更新问答失败，请稍后重试' : '创建问答失败，请稍后重试');
    } finally {
      setSaving(false);
    }
  };

  const toggleEnabled = async (record: QaPairVO, enabled: boolean) => {
    if (!id || busyQaId) return;
    setBusyQaId(record.qaId);
    try {
      await setKnowledgeQaPairEnabled(id, record.qaId, enabled);
      setItems((current) => current.map((item) =>
        item.qaId === record.qaId ? { ...item, enabled } : item
      ));
      message.success(enabled ? '问答已启用' : '问答已停用');
    } catch (error) {
      const code = businessCode(error);
      message.error(code === 44001
        ? '知识库不可用 / 可能已被删除，或你没有访问权限'
        : '修改问答状态失败，请稍后重试');
    } finally {
      setBusyQaId(null);
    }
  };

  const removeItem = (record: QaPairVO) => {
    Modal.confirm({
      title: '删除这条问答？',
      content: '删除后无法恢复，该问答也不会再参与检索。',
      okText: '确认删除',
      okType: 'danger',
      cancelText: '取消',
      onOk: async () => {
        if (!id) return;
        setBusyQaId(record.qaId);
        try {
          await deleteKnowledgeQaPair(id, record.qaId);
          setItems((current) => current.filter((item) => item.qaId !== record.qaId));
          message.success('问答已删除');
        } catch (error) {
          const code = businessCode(error);
          message.error(code === 44001
            ? '知识库不可用 / 可能已被删除，或你没有访问权限'
            : '删除问答失败，请稍后重试');
          throw error;
        } finally {
          setBusyQaId(null);
        }
      },
    });
  };

  const handleRevectorize = () => {
    if (!id || revectorizing) return;
    Modal.confirm({
      title: '重建全部问答向量？',
      content: '系统会同步处理当前知识库中的全部问答。处理期间请不要重复提交。',
      okText: '开始重建',
      cancelText: '取消',
      onOk: async () => {
        setRevectorizing(true);
        try {
          const count = await revectorizeKnowledgeQaPairs(id);
          message.success(`问答向量重建完成，本次处理 ${count} 条`);
          await fetchData();
        } catch (error) {
          const code = businessCode(error);
          message.error(code === 44001
            ? '知识库不可用 / 可能已被删除，或你没有访问权限'
            : '重建问答向量失败，请检查模型配置后重试');
          throw error;
        } finally {
          setRevectorizing(false);
        }
      },
    });
  };

  const filteredItems = useMemo(() => {
    const q = keyword.trim().toLocaleLowerCase();
    return items.filter((item) => {
      if (q && !item.question.toLocaleLowerCase().includes(q)
        && !item.answer.toLocaleLowerCase().includes(q)) return false;
      if (statusFilter === 'ENABLED' && !item.enabled) return false;
      if (statusFilter === 'DISABLED' && item.enabled) return false;
      if (vectorFilter === 'PENDING' && item.vectorized) return false;
      if (vectorFilter === 'READY' && !item.vectorized) return false;
      return true;
    });
  }, [items, keyword, statusFilter, vectorFilter]);

  const pendingCount = items.filter((item) => !item.vectorized).length;
  const enabledCount = items.filter((item) => item.enabled).length;

  const columns: ColumnsType<QaPairVO> = [
    {
      title: '问题 / 答案',
      key: 'content',
      render: (_, record) => (
        <div style={{ opacity: record.enabled ? 1 : 0.48, minWidth: 220 }}>
          <Text strong style={{ display: 'block', marginBottom: 6 }}>{record.question}</Text>
          <Paragraph
            type="secondary"
            ellipsis={{ rows: 2, expandable: true, symbol: '展开' }}
            style={{ marginBottom: 0, whiteSpace: 'pre-wrap' }}
          >
            {record.answer}
          </Paragraph>
          {!record.enabled && (
            <Text type="secondary" style={{ fontSize: 12 }}>停用后不参与检索</Text>
          )}
        </div>
      ),
    },
    {
      title: '关联文档',
      dataIndex: 'documentId',
      width: 180,
      render: (documentId: string | null) => {
        if (!documentId) return <Text type="secondary">未关联</Text>;
        const doc = documents.find((item) => item.docId === documentId);
        return <Tooltip title={documentId}><Text>{doc?.originalName || '关联文档'}</Text></Tooltip>;
      },
    },
    {
      title: '向量状态',
      dataIndex: 'vectorized',
      width: 130,
      render: (vectorized: boolean) => vectorized
        ? <Tag color="success" icon={<CheckCircleOutlined />}>已向量化</Tag>
        : <Tag color="warning">待向量化</Tag>,
    },
    {
      title: '状态',
      dataIndex: 'enabled',
      width: 100,
      render: (enabled: boolean, record) => (
        <Switch
          size="small"
          checked={enabled}
          loading={busyQaId === record.qaId}
          checkedChildren="启用"
          unCheckedChildren="停用"
          onChange={(checked) => void toggleEnabled(record, checked)}
        />
      ),
    },
    {
      title: '更新时间',
      dataIndex: 'updatedAt',
      width: 150,
      render: (value: string) => <Text type="secondary">{formatDate(value)}</Text>,
    },
    {
      title: '操作',
      key: 'actions',
      width: 130,
      fixed: 'right',
      render: (_, record) => (
        <Space size={4}>
          <Tooltip title="编辑">
            <Button type="text" size="small" icon={<EditOutlined />} onClick={() => openEdit(record)} />
          </Tooltip>
          <Tooltip title="删除">
            <Button
              type="text"
              danger
              size="small"
              icon={<DeleteOutlined />}
              loading={busyQaId === record.qaId}
              onClick={() => removeItem(record)}
            />
          </Tooltip>
        </Space>
      ),
    },
  ];

  if (!id) {
    return <ErrorState type="notfound" title="缺少知识库 ID" description="请从知识库详情页进入 FAQ 管理。" />;
  }

  if (loading) return <LoadingState mode="page" rows={5} />;
  if (unavailable) {
    return (
      <div style={{ padding: 24 }}>
        <ErrorState
          type="notfound"
          title={unavailable === 'DISABLED' ? '知识库已停用' : '知识库不可访问'}
          description="知识库不可用 / 可能已被删除，或你没有访问权限。"
          onRetry={() => setRefreshKey((value) => value + 1)}
        />
      </div>
    );
  }
  if (loadError) {
    return <div style={{ padding: 24 }}><ErrorState type="network" description="FAQ 数据加载失败，请确认服务可用后重试。" onRetry={() => setRefreshKey((value) => value + 1)} /></div>;
  }

  return (
    <div className="knowledge-qa-page" style={{ padding: 24, color: token.colorText, maxWidth: 1440, margin: '0 auto' }}>
      <div style={{ display: 'flex', alignItems: 'center', gap: 12, marginBottom: 20, flexWrap: 'wrap' }}>
        <Button type="text" icon={<ArrowLeftOutlined />} onClick={() => navigate(`/app/knowledge/${id}`)}>
          返回知识库
        </Button>
        <div style={{ flex: 1, minWidth: 180 }}>
          <Title level={3} style={{ margin: 0 }}>FAQ 问答管理</Title>
          <Text type="secondary">{kbName} · 管理知识库中的标准问题与答案</Text>
        </div>
        <Space wrap>
          <Button icon={<ReloadOutlined />} onClick={() => setRefreshKey((value) => value + 1)}>刷新</Button>
          <Button
            icon={<SyncOutlined />}
            loading={revectorizing}
            disabled={items.length === 0}
            onClick={handleRevectorize}
          >
            重建全部向量
          </Button>
          <Button type="primary" icon={<PlusOutlined />} onClick={openCreate}>新增问答</Button>
        </Space>
      </div>

      <Alert
        type="info"
        showIcon
        message="问答检索说明"
        description="只有已启用且已向量化的问答才能参与检索。问题修改会触发向量重新计算，单独修改答案不会重算。"
        style={{ marginBottom: 16 }}
      />

      <div style={{ display: 'grid', gridTemplateColumns: 'repeat(3, minmax(0, 1fr))', gap: 12, marginBottom: 16 }}>
        <Card size="small"><Text type="secondary">问答总数</Text><Title level={3} style={{ margin: '6px 0 0' }}>{items.length}</Title></Card>
        <Card size="small"><Text type="secondary">已启用</Text><Title level={3} style={{ margin: '6px 0 0' }}>{enabledCount}</Title></Card>
        <Card size="small"><Text type="secondary">待向量化</Text><Title level={3} style={{ margin: '6px 0 0', color: pendingCount ? token.colorWarning : token.colorSuccess }}>{pendingCount}</Title></Card>
      </div>

      {pendingCount > 0 && (
        <Alert
          type="warning"
          showIcon
          message={`${pendingCount} 条问答尚未向量化，当前无法通过检索命中`}
          description={<Button type="link" size="small" icon={<SyncOutlined />} loading={revectorizing} onClick={handleRevectorize} style={{ paddingInline: 0 }}>立即重建向量</Button>}
          style={{ marginBottom: 16 }}
        />
      )}

      <Card>
        <div style={{ display: 'flex', justifyContent: 'space-between', gap: 12, flexWrap: 'wrap', marginBottom: 16 }}>
          <Input.Search
            allowClear
            placeholder="搜索问题或答案"
            value={keyword}
            onChange={(event) => setKeyword(event.target.value)}
            style={{ width: 280, maxWidth: '100%' }}
          />
          <Space wrap>
            <Select
              value={statusFilter}
              onChange={setStatusFilter}
              options={[
                { value: 'ALL', label: '全部状态' },
                { value: 'ENABLED', label: '仅启用' },
                { value: 'DISABLED', label: '仅停用' },
              ]}
              style={{ width: 120 }}
            />
            <Select
              value={vectorFilter}
              onChange={setVectorFilter}
              options={[
                { value: 'ALL', label: '全部向量状态' },
                { value: 'PENDING', label: '待向量化' },
                { value: 'READY', label: '已向量化' },
              ]}
              style={{ width: 140 }}
            />
          </Space>
        </div>

        {items.length === 0 ? (
          <EmptyState
            type="list"
            title="还没有 FAQ 问答"
            description="添加常见问题及标准答案，向量化后即可参与知识库检索。"
            action={<Button type="primary" icon={<PlusOutlined />} onClick={openCreate}>新增问答</Button>}
          />
        ) : filteredItems.length === 0 ? (
          <EmptyState type="search" title="没有匹配的问答" description="请调整搜索词或筛选条件。" />
        ) : (
          <Table<QaPairVO>
            rowKey="qaId"
            size="middle"
            columns={columns}
            dataSource={filteredItems}
            scroll={{ x: 980 }}
            rowClassName={(record) => record.enabled ? '' : 'knowledge-qa-row-disabled'}
            pagination={{ pageSize: 10, showSizeChanger: true, pageSizeOptions: ['10', '20', '50'], showTotal: (total) => `共 ${total} 条问答` }}
          />
        )}
      </Card>

      <Modal
        title={editing ? '编辑问答' : '新增问答'}
        open={modalOpen}
        onCancel={() => setModalOpen(false)}
        onOk={() => void submitForm()}
        confirmLoading={saving}
        okText={editing ? '保存修改' : '创建问答'}
        cancelText="取消"
        destroyOnClose
        width={680}
      >
        <Form form={form} layout="vertical" preserve={false}>
          <Form.Item
            label="问题"
            name="question"
            rules={[
              { required: true, whitespace: true, message: '请输入问题' },
              { max: 2000, message: '问题不能超过 2000 个字符' },
            ]}
          >
            <TextArea rows={3} maxLength={2000} showCount placeholder="输入用户可能提出的问题" />
          </Form.Item>
          <Form.Item
            label="答案"
            name="answer"
            rules={[
              { required: true, whitespace: true, message: '请输入答案' },
              { max: 8000, message: '答案不能超过 8000 个字符' },
            ]}
          >
            <TextArea rows={7} maxLength={8000} showCount placeholder="输入该问题对应的标准答案" />
          </Form.Item>
          <Form.Item label="关联文档（可选）" name="documentId">
            <Select
              allowClear
              showSearch
              optionFilterProp="label"
              placeholder={documents.length ? '选择所属文档，不选则作为独立问答' : '暂时没有可选文档，可不关联'}
              options={documents.map((doc) => ({ value: doc.docId, label: `${doc.originalName} · ${doc.status}` }))}
              notFoundContent="没有可选文档"
            />
          </Form.Item>
          {editing && (
            <Alert
              type="info"
              showIcon
              message="向量更新规则"
              description="只有问题内容发生变化时后端才会重新计算向量；只修改答案不会触发向量重算。"
            />
          )}
        </Form>
      </Modal>

      <style>{`
        .knowledge-qa-row-disabled > td { color: ${token.colorTextTertiary}; background: ${token.colorFillQuaternary}; }
        @media (max-width: 768px) {
          .knowledge-qa-page { padding: 16px; }
        }
      `}</style>
    </div>
  );
}
