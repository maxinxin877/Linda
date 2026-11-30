import { useCallback, useEffect, useMemo, useState } from 'react';
import {
  Alert, Button, Card, Col, Empty, Form, Input, InputNumber, Modal, Row,
  Select, Space, Spin, Statistic, Table, Tag, Typography, theme,
} from 'antd';
import type { ColumnsType } from 'antd/es/table';
import {
  ArrowLeftOutlined, DeleteOutlined, EditOutlined, PlayCircleOutlined,
  PlusOutlined, ReloadOutlined,
} from '@ant-design/icons';
import { useNavigate, useParams } from 'react-router-dom';
import { http } from '@/utils/request';
import {
  createKnowledgeEvalCase, createKnowledgeEvalSet, deleteKnowledgeEvalCase,
  deleteKnowledgeEvalSet, listKnowledgeEvalCases, listKnowledgeEvalSets,
  runKnowledgeEvalCase, runKnowledgeEvalSet, updateKnowledgeEvalCase,
  updateKnowledgeEvalSet,
} from '@/api/knowledgeEval';
import type {
  KnowledgeEvalCase, KnowledgeEvalRunCase, KnowledgeEvalRunResult, KnowledgeEvalSet,
} from '@/api/knowledgeEval';
import { getKnowledgeBase } from '@/api/knowledge';
import { message } from '@/utils/message';

const { Title, Text, Paragraph } = Typography;

interface DocumentOption { docId: string; originalName: string; status: string }
interface ChunkOption { chunkId: string; chunkOrd: number; content: string }

function asList<T>(value: { list?: T[] } | T[] | null | undefined): T[] {
  if (Array.isArray(value)) return value;
  return value?.list ?? [];
}

function KnowledgeEvalPage() {
  const { id: kbId } = useParams();
  const navigate = useNavigate();
  const { token } = theme.useToken();
  const [setForm] = Form.useForm<{ name: string; description?: string }>();
  const [caseForm] = Form.useForm<{
    question: string; expectedDocumentIds: string[]; expectedChunkIds: string[]; notes?: string;
  }>();

  const [kbName, setKbName] = useState('知识库');
  const [sets, setSets] = useState<KnowledgeEvalSet[]>([]);
  const [selectedSetId, setSelectedSetId] = useState<string>();
  const selectedSet = sets.find((item) => item.evalSetId === selectedSetId) ?? null;
  const [cases, setCases] = useState<KnowledgeEvalCase[]>([]);
  const [loading, setLoading] = useState(true);
  const [caseLoading, setCaseLoading] = useState(false);
  const [caseLoadError, setCaseLoadError] = useState('');
  const [loadError, setLoadError] = useState('');
  const [refreshKey, setRefreshKey] = useState(0);
  const [setModalOpen, setSetModalOpen] = useState(false);
  const [editingSet, setEditingSet] = useState<KnowledgeEvalSet | null>(null);
  const [caseModalOpen, setCaseModalOpen] = useState(false);
  const [editingCase, setEditingCase] = useState<KnowledgeEvalCase | null>(null);
  const [saving, setSaving] = useState(false);
  const [documents, setDocuments] = useState<DocumentOption[]>([]);
  const [chunks, setChunks] = useState<ChunkOption[]>([]);
  const [chunkLoading, setChunkLoading] = useState(false);
  const [runConfig, setRunConfig] = useState<{ topK?: number; minScore?: number; hybridAlpha?: number }>({});
  const [running, setRunning] = useState(false);
  const [runResult, setRunResult] = useState<KnowledgeEvalRunResult | null>(null);
  const [caseRunResult, setCaseRunResult] = useState<KnowledgeEvalRunCase | null>(null);
  const [caseRunningId, setCaseRunningId] = useState<string | null>(null);

  const loadSets = useCallback(async () => {
    if (!kbId) return;
    setLoading(true);
    setLoadError('');
    try {
      const [setData, kb] = await Promise.all([
        listKnowledgeEvalSets(kbId, { silent: true }),
        getKnowledgeBase(kbId, { silent: true }).catch(() => null),
      ]);
      const nextSets = asList(setData);
      setSets(nextSets);
      setKbName(kb?.name ?? '知识库');
      setSelectedSetId((current) =>
        current && nextSets.some((item) => item.evalSetId === current)
          ? current : nextSets[0]?.evalSetId
      );
    } catch {
      setLoadError('评测集暂时无法加载。接口可能尚未部署，后端完成后可直接联调。');
    } finally {
      setLoading(false);
    }
  }, [kbId]);

  useEffect(() => { void loadSets(); }, [loadSets, refreshKey]);

  useEffect(() => {
    if (!kbId || !selectedSetId) { setCases([]); return; }
    let ignore = false;
    setCaseLoading(true);
    setCaseLoadError('');
    setRunResult(null);
    listKnowledgeEvalCases(kbId, selectedSetId, { silent: true })
      .then((data) => { if (!ignore) setCases(asList(data)); })
      .catch(() => {
        if (!ignore) {
          setCases([]);
          setCaseLoadError('用例列表暂时无法加载。请确认评测用例接口已部署，或稍后重试。');
        }
      })
      .finally(() => { if (!ignore) setCaseLoading(false); });
    return () => { ignore = true; };
  }, [kbId, selectedSetId, refreshKey]);

  useEffect(() => {
    if (!kbId) return;
    let ignore = false;
    http.get<{ list: DocumentOption[] }>(`/knowledge-bases/${kbId}/documents`, {
      silent: true, params: { page: 1, pageSize: 100, status: 'READY' },
    }).then((data) => { if (!ignore) setDocuments(data.list ?? []); })
      .catch(() => { if (!ignore) setDocuments([]); });
    return () => { ignore = true; };
  }, [kbId]);

  const openCreateSet = () => {
    setEditingSet(null);
    setForm.setFieldsValue({ name: '', description: '' });
    setSetModalOpen(true);
  };
  const openEditSet = (item: KnowledgeEvalSet) => {
    setEditingSet(item);
    setForm.setFieldsValue({ name: item.name, description: item.description ?? '' });
    setSetModalOpen(true);
  };
  const saveSet = async () => {
    if (!kbId) return;
    const values = await setForm.validateFields().catch(() => null);
    if (!values) return;
    setSaving(true);
    try {
      const body = { name: values.name.trim(), description: values.description?.trim() || '' };
      if (editingSet) await updateKnowledgeEvalSet(kbId, editingSet.evalSetId, body);
      else await createKnowledgeEvalSet(kbId, body);
      message.success(editingSet ? '评测集已更新' : '评测集已创建');
      setSetModalOpen(false);
      setRefreshKey((v) => v + 1);
    } catch {
      message.error('保存评测集失败，请检查接口或稍后重试');
    } finally { setSaving(false); }
  };

  const removeSet = (item: KnowledgeEvalSet) => {
    Modal.confirm({
      title: '删除评测集？',
      content: `删除「${item.name}」后，该集合下的 ${item.caseCount} 条用例也将不可用。`,
      okButtonProps: { danger: true },
      onOk: async () => {
        if (!kbId) return;
        await deleteKnowledgeEvalSet(kbId, item.evalSetId);
        message.success('评测集已删除');
        setRefreshKey((v) => v + 1);
      },
    });
  };

  const openCreateCase = () => {
    setEditingCase(null);
    caseForm.setFieldsValue({ question: '', expectedDocumentIds: [], expectedChunkIds: [], notes: '' });
    setChunks([]);
    setCaseModalOpen(true);
  };
  const openEditCase = (item: KnowledgeEvalCase) => {
    setEditingCase(item);
    caseForm.setFieldsValue({
      question: item.question,
      expectedDocumentIds: item.expectedDocumentIds ?? [],
      expectedChunkIds: item.expectedChunkIds ?? [],
      notes: item.notes ?? '',
    });
    setCaseModalOpen(true);
  };

  const selectedDocIds = Form.useWatch('expectedDocumentIds', caseForm) ?? [];
  useEffect(() => {
    if (!kbId || !caseModalOpen || selectedDocIds.length === 0) { setChunks([]); return; }
    let ignore = false;
    setChunkLoading(true);
    Promise.all(selectedDocIds.map((docId: string) =>
      http.get<{ list: ChunkOption[] }>(`/documents/${docId}/chunks`, {
        silent: true, params: { page: 1, pageSize: 100, enabled: true },
      }).then((data) => data.list ?? []).catch(() => [])
    )).then((groups) => {
      if (!ignore) setChunks(groups.flat());
    }).finally(() => { if (!ignore) setChunkLoading(false); });
    return () => { ignore = true; };
  }, [kbId, caseModalOpen, selectedDocIds]);

  const saveCase = async () => {
    if (!kbId || !selectedSetId) return;
    const values = await caseForm.validateFields().catch(() => null);
    if (!values) return;
    setSaving(true);
    try {
      const body = {
        question: values.question.trim(),
        expectedDocumentIds: values.expectedDocumentIds ?? [],
        expectedChunkIds: values.expectedChunkIds ?? [],
        notes: values.notes?.trim() || '',
      };
      if (editingCase) await updateKnowledgeEvalCase(kbId, selectedSetId, editingCase.caseId, body);
      else await createKnowledgeEvalCase(kbId, selectedSetId, body);
      message.success(editingCase ? '用例已更新' : '用例已添加');
      setCaseModalOpen(false);
      setRefreshKey((v) => v + 1);
    } catch {
      message.error('保存用例失败，请检查接口或稍后重试');
    } finally { setSaving(false); }
  };

  const removeCase = (item: KnowledgeEvalCase) => {
    Modal.confirm({
      title: '删除这条用例？', content: item.question,
      okButtonProps: { danger: true },
      onOk: async () => {
        if (!kbId || !selectedSetId) return;
        await deleteKnowledgeEvalCase(kbId, selectedSetId, item.caseId);
        message.success('用例已删除');
        setRefreshKey((v) => v + 1);
      },
    });
  };

  const runAll = async () => {
    if (!kbId || !selectedSetId || cases.length === 0) return;
    setRunning(true);
    setRunResult(null);
    try {
      const result = await runKnowledgeEvalSet(kbId, selectedSetId, runConfig);
      setRunResult(result);
      message.success(`评测完成，共运行 ${result.caseCount} 条用例`);
    } catch {
      message.error('评测跑批失败。跑批为同步操作，请勿重复点击；可检查接口后重试。');
    } finally { setRunning(false); }
  };

  const runOne = async (item: KnowledgeEvalCase) => {
    if (!kbId || !selectedSetId) return;
    setCaseRunningId(item.caseId);
    try {
      const result = await runKnowledgeEvalCase(kbId, selectedSetId, item.caseId, runConfig);
      setCaseRunResult(result);
    } catch { message.error('单条用例评测失败'); }
    finally { setCaseRunningId(null); }
  };

  const caseColumns: ColumnsType<KnowledgeEvalCase> = useMemo(() => [
    { title: '问题', dataIndex: 'question', key: 'question', render: (value: string, item) => (
      <Space direction="vertical" size={2}>
        <Text>{value}</Text>
        {item.notes && <Text type="secondary" style={{ fontSize: 12 }}>{item.notes}</Text>}
      </Space>
    ) },
    { title: '期望文档', dataIndex: 'expectedDocumentIds', width: 100, render: (v: string[]) => `${v?.length ?? 0} 篇` },
    { title: '期望切片', dataIndex: 'expectedChunkIds', width: 100, render: (v: string[]) => `${v?.length ?? 0} 条` },
    { title: '操作', key: 'actions', width: 190, render: (_, item) => (
      <Space size={4}>
        <Button size="small" icon={<PlayCircleOutlined />} loading={caseRunningId === item.caseId} onClick={() => void runOne(item)}>单条运行</Button>
        <Button size="small" type="text" icon={<EditOutlined />} onClick={() => openEditCase(item)} />
        <Button size="small" type="text" danger icon={<DeleteOutlined />} onClick={() => removeCase(item)} />
      </Space>
    ) },
  ], [caseRunningId, selectedSetId, kbId]);

  const runColumns: ColumnsType<KnowledgeEvalRunResult['cases'][number]> = [
    { title: '问题', dataIndex: 'question', key: 'question', ellipsis: true },
    { title: '命中', dataIndex: 'hit', width: 80, render: (v: boolean) => v ? <Tag color="success">命中</Tag> : <Tag color="error">未命中</Tag> },
    { title: '首个命中名次', dataIndex: 'rank', width: 120, render: (v: number) => v > 0 ? v : '—' },
    { title: '文档召回', dataIndex: 'docRecall', width: 100, render: (v: number) => `${(v * 100).toFixed(1)}%` },
    { title: '切片召回', dataIndex: 'chunkRecall', width: 100, render: (v: number) => `${(v * 100).toFixed(1)}%` },
    { title: '耗时', dataIndex: 'costMs', width: 90, render: (v: number) => `${v} ms` },
  ];

  if (!kbId) return <Alert type="error" message="缺少知识库 ID" />;

  return (
    <div style={{ padding: 24, color: token.colorText }}>
      <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', gap: 16, flexWrap: 'wrap', marginBottom: 20 }}>
        <Space direction="vertical" size={4}>
          <Space wrap>
            <Button size="small" icon={<ArrowLeftOutlined />} onClick={() => navigate(`/app/knowledge/${kbId}`)}>返回知识库</Button>
            <Title level={4} style={{ margin: 0 }}>检索评测</Title>
          </Space>
          <Text type="secondary">{kbName} · 通过固定问题和期望命中，衡量检索质量变化</Text>
        </Space>
        <Space>
          <Button icon={<ReloadOutlined />} onClick={() => setRefreshKey((v) => v + 1)}>刷新</Button>
          <Button type="primary" icon={<PlusOutlined />} onClick={openCreateSet}>新建评测集</Button>
        </Space>
      </div>

      {loadError && <Alert type="warning" showIcon message={loadError} style={{ marginBottom: 16 }} />}
      <Row gutter={[16, 16]}>
        <Col xs={24} lg={7}>
          <Card title="评测集" extra={<Button type="text" size="small" icon={<PlusOutlined />} onClick={openCreateSet} />}
            bodyStyle={{ padding: 8 }}>
            {loading ? <div style={{ padding: 32, textAlign: 'center' }}><Spin /></div> : sets.length === 0 ? (
              <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="还没有评测集" />
            ) : sets.map((item) => (
              <div key={item.evalSetId} onClick={() => { setSelectedSetId(item.evalSetId); setRunResult(null); }}
                style={{ padding: '12px 10px', borderRadius: 8, cursor: 'pointer', marginBottom: 4,
                  background: selectedSetId === item.evalSetId ? token.colorPrimaryBg : 'transparent',
                  border: `1px solid ${selectedSetId === item.evalSetId ? token.colorPrimaryBorder : 'transparent'}` }}>
                <div style={{ display: 'flex', justifyContent: 'space-between', gap: 8 }}>
                  <Text strong ellipsis>{item.name}</Text>
                  <Text type="secondary" style={{ whiteSpace: 'nowrap', fontSize: 12 }}>{item.caseCount} 条</Text>
                </div>
                {item.description && <Paragraph type="secondary" ellipsis={{ rows: 2 }} style={{ margin: '4px 0 0', fontSize: 12 }}>{item.description}</Paragraph>}
                {selectedSetId === item.evalSetId && <div style={{ marginTop: 8, display: 'flex', gap: 4 }}>
                  <Button size="small" icon={<EditOutlined />} onClick={(e) => { e.stopPropagation(); openEditSet(item); }}>编辑</Button>
                  <Button size="small" danger icon={<DeleteOutlined />} onClick={(e) => { e.stopPropagation(); removeSet(item); }}>删除</Button>
                </div>}
              </div>
            ))}
          </Card>
        </Col>
        <Col xs={24} lg={17}>
          <Card
            title={selectedSet ? <Space wrap><span>{selectedSet.name}</span><Tag>{cases.length} 条用例</Tag></Space> : '用例列表'}
            extra={selectedSet && <Space wrap>
              <Button icon={<PlusOutlined />} onClick={openCreateCase}>添加用例</Button>
              <Button type="primary" icon={<PlayCircleOutlined />} loading={running} disabled={cases.length === 0} onClick={() => void runAll()}>
                {running ? `正在运行 ${cases.length} 条` : '运行全部'}
              </Button>
            </Space>}
          >
            {!selectedSet ? <Empty description="请先创建或选择一个评测集" /> : <>
              <Row gutter={[8, 8]} style={{ marginBottom: 16 }}>
                <Col xs={8} sm={6}>
                  <Text type="secondary" style={{ fontSize: 12 }}>TopK（可选）</Text>
                  <InputNumber min={1} max={20} value={runConfig.topK} placeholder="库级默认" style={{ width: '100%' }} onChange={(v) => setRunConfig((p) => ({ ...p, topK: v ?? undefined }))} />
                </Col>
                <Col xs={8} sm={6}>
                  <Text type="secondary" style={{ fontSize: 12 }}>相似度阈值</Text>
                  <InputNumber min={0} max={1} step={0.01} value={runConfig.minScore} placeholder="默认值" style={{ width: '100%' }} onChange={(v) => setRunConfig((p) => ({ ...p, minScore: v ?? undefined }))} />
                </Col>
                <Col xs={8} sm={6}>
                  <Text type="secondary" style={{ fontSize: 12 }}>混合权重 α</Text>
                  <InputNumber min={0} max={1} step={0.05} value={runConfig.hybridAlpha} placeholder="库级默认" style={{ width: '100%' }} onChange={(v) => setRunConfig((p) => ({ ...p, hybridAlpha: v ?? undefined }))} />
                </Col>
              </Row>
              {caseLoadError && <Alert type="warning" showIcon message={caseLoadError} style={{ marginBottom: 12 }} />}
              {caseLoading ? <div style={{ padding: 36, textAlign: 'center' }}><Spin /></div> : (
                <Table rowKey="caseId" size="middle" columns={caseColumns} dataSource={cases} pagination={{ pageSize: 8, showSizeChanger: true }}
                  locale={{ emptyText: '还没有用例，点击「添加用例」开始构建评测集' }} />
              )}
            </>}
          </Card>

          {runResult && <Card title="本次跑批结果" style={{ marginTop: 16 }} extra={<Text type="secondary">总耗时 {runResult.costMs} ms</Text>}>
            <Row gutter={[16, 16]}>
              <Col xs={12} sm={6}><Statistic title="命中率" value={runResult.hitRate * 100} precision={1} suffix="%" /></Col>
              <Col xs={12} sm={6}><Statistic title="MRR" value={runResult.mrr} precision={3} /></Col>
              <Col xs={12} sm={6}><Statistic title="平均文档召回" value={runResult.meanDocRecall * 100} precision={1} suffix="%" /></Col>
              <Col xs={12} sm={6}><Statistic title="平均切片召回" value={runResult.meanChunkRecall * 100} precision={1} suffix="%" /></Col>
            </Row>
            <Text type="secondary" style={{ display: 'block', margin: '12px 0' }}>
              命中 {runResult.hitCount} / {runResult.caseCount} 条 · TopK {runResult.topK} · 阈值 {runResult.minScore ?? '默认'} · 混合权重 {runResult.hybridAlpha ?? '纯向量'}
            </Text>
            <Table rowKey="caseId" size="small" columns={runColumns} dataSource={runResult.cases ?? []} pagination={{ pageSize: 8 }} />
          </Card>}
        </Col>
      </Row>

      <Modal title={editingSet ? '编辑评测集' : '新建评测集'} open={setModalOpen} onCancel={() => setSetModalOpen(false)} onOk={() => void saveSet()} confirmLoading={saving} destroyOnClose>
        <Form form={setForm} layout="vertical">
          <Form.Item name="name" label="评测集名称" rules={[{ required: true, whitespace: true, message: '请输入名称' }, { max: 128, message: '最多 128 个字符' }]}>
            <Input maxLength={128} placeholder="例如：客服常见问题回归集" />
          </Form.Item>
          <Form.Item name="description" label="描述" rules={[{ max: 2000, message: '最多 2000 个字符' }]}>
            <Input.TextArea rows={3} maxLength={2000} showCount placeholder="说明这组评测用例覆盖的场景" />
          </Form.Item>
        </Form>
      </Modal>

      <Modal title={editingCase ? '编辑评测用例' : '添加评测用例'} open={caseModalOpen} onCancel={() => setCaseModalOpen(false)} onOk={() => void saveCase()} confirmLoading={saving} width={720} destroyOnClose>
        <Form form={caseForm} layout="vertical">
          <Form.Item name="question" label="测试问题" rules={[{ required: true, whitespace: true, message: '请输入测试问题' }, { max: 2000, message: '最多 2000 个字符' }]}>
            <Input.TextArea rows={3} maxLength={2000} showCount placeholder="输入用户实际可能提出的问题" />
          </Form.Item>
          <Form.Item name="expectedDocumentIds" label="期望命中的文档" extra="选择该问题应该召回的文档；只展示 READY 文档。">
            <Select mode="multiple" allowClear showSearch optionFilterProp="label" placeholder="选择文档，不需要手填 ID"
              options={documents.map((doc) => ({ value: doc.docId, label: doc.originalName }))} />
          </Form.Item>
          <Form.Item name="expectedChunkIds" label="期望命中的切片" extra="可选；先选择文档，再从对应文档的切片中选择。">
            <Select mode="multiple" allowClear showSearch optionFilterProp="label" loading={chunkLoading}
              placeholder={selectedDocIds.length ? '选择期望切片' : '请先选择期望文档'} disabled={!selectedDocIds.length}
              options={chunks.map((chunk) => ({ value: chunk.chunkId, label: `#${chunk.chunkOrd} · ${chunk.content.slice(0, 70)}` }))} />
          </Form.Item>
          <Form.Item name="notes" label="备注" rules={[{ max: 2000, message: '最多 2000 个字符' }]}>
            <Input.TextArea rows={2} maxLength={2000} showCount placeholder="可记录判定依据或补充说明" />
          </Form.Item>
        </Form>
      </Modal>

      <Modal title="单条评测结果" open={!!caseRunResult} onCancel={() => setCaseRunResult(null)} footer={<Button onClick={() => setCaseRunResult(null)}>关闭</Button>} width={680}>
        {caseRunResult && <Space direction="vertical" style={{ width: '100%' }} size={12}>
          <Alert type={caseRunResult.hit ? 'success' : 'warning'} showIcon message={caseRunResult.hit ? '命中期望结果' : '未命中期望结果'} description={`首个命中名次：${caseRunResult.rank > 0 ? caseRunResult.rank : '未命中'} · 耗时：${caseRunResult.costMs} ms`} />
          <Text type="secondary">文档召回 {(caseRunResult.docRecall * 100).toFixed(1)}% · 切片召回 {(caseRunResult.chunkRecall * 100).toFixed(1)}%</Text>
          <div><Text strong>返回文档 ID</Text><Paragraph copyable>{caseRunResult.returnedDocIds?.join('\n') || '无'}</Paragraph></div>
          <div><Text strong>返回切片 ID</Text><Paragraph copyable>{caseRunResult.returnedChunkIds?.join('\n') || '无'}</Paragraph></div>
        </Space>}
      </Modal>
    </div>
  );
}

export default KnowledgeEvalPage;
