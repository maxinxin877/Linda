import { useEffect, useState } from 'react';
import {
  Button,
  Card,
  Col,
  Form,
  Input,
  InputNumber,
  Layout,
  Modal,
  Row,
  Select,
  Space,
  Spin,
  Tag,
  Typography,
  message
} from 'antd';
import { useNavigate, useParams } from 'react-router-dom';
import { CloseOutlined } from '@ant-design/icons';
import { streamChat } from '../api/chat';
import {
  getAgent,
  getBindings,
  getDraft,
  getKnowledgeBases,
  getModelConfigs,
  getPlugins,
  getWorkflows,
  publishAgent,
  saveDraft,
  saveKnowledgeBindings,
  savePluginBindings,
  saveWorkflowBindings,
  updateAgent,
  type AgentDraft,
  type AgentInput,
  type AgentItem,
  type KnowledgeBaseOption,
  type ModelConfig,
  type PluginOption,
  type WorkflowOption
} from '../api/agents';

export default function AgentEditPage() {
  const { agentId = '' } = useParams();
  const navigate = useNavigate();
  const [agent, setAgent] = useState<AgentItem>();
  const [draft, setDraft] = useState<AgentDraft>();
  const [models, setModels] = useState<ModelConfig[]>([]);
  const [resources, setResources] = useState({ plugins: 0, 'knowledge-bases': 0, workflows: 0 });
  const [resourceNames, setResourceNames] = useState({ plugins: [] as string[], 'knowledge-bases': [] as string[], workflows: [] as string[] });
  const [resourceType, setResourceType] = useState<'plugins' | 'knowledge-bases' | 'workflows'>();
  const [resourceOptions, setResourceOptions] = useState<Array<PluginOption | KnowledgeBaseOption | WorkflowOption>>([]);
  const [selectedResources, setSelectedResources] = useState<string[]>([]);
  const [loading, setLoading] = useState(true);
  const [saving, setSaving] = useState(false);
  const [publishing, setPublishing] = useState(false);
  const [previewOpen, setPreviewOpen] = useState(false);
  const [previewText, setPreviewText] = useState('');
  const [previewMessages, setPreviewMessages] = useState<Array<{ role: 'user' | 'assistant'; content: string }>>([]);
  const [previewConversationId, setPreviewConversationId] = useState<string>();
  const [previewRunning, setPreviewRunning] = useState(false);
  const [previewError, setPreviewError] = useState<string | null>(null);
  const [form] = Form.useForm();
  useEffect(() => {
    void Promise.all([
      getAgent(agentId),
      getDraft(agentId),
      getBindings(agentId, 'plugins'),
      getBindings(agentId, 'knowledge-bases'),
      getBindings(agentId, 'workflows'),
      getModelConfigs()
    ])
      .then(([a, d, p, k, w, modelPage]) => {
        setAgent(a);
        setDraft(d);
        setResources({ plugins: p.length, 'knowledge-bases': k.length, workflows: w.length });
        setModels(modelPage.items ?? modelPage.list ?? []);
        form.setFieldsValue({ ...a, ...d });
        void Promise.all([getPlugins(), getKnowledgeBases(), getWorkflows()])
          .then(([plugins, knowledgeBases, workflows]) => {
            const pluginMap = new Map(plugins.list.map((item) => [String(item.id), item.name]));
            const kbMap = new Map(knowledgeBases.list.map((item) => [String(item.kbId), item.name]));
            const workflowMap = new Map(workflows.list.map((item) => [String(item.workflowId), item.name]));
            setResourceNames({
              plugins: p.map((item: any) => pluginMap.get(String(item.pluginId))).filter(Boolean) as string[],
              'knowledge-bases': k.map((item: any) => kbMap.get(String(item.resourceId))).filter(Boolean) as string[],
              workflows: w.map((item: any) => workflowMap.get(String(item.resourceId))).filter(Boolean) as string[]
            });
          })
          .catch(() => message.error('资源名称加载失败，请刷新后重试'));
      })
      .catch(() => message.error('Agent 配置加载失败，请刷新后重试'))
      .finally(() => setLoading(false));
  }, [agentId, form]);
  const save = async (values: AgentInput & AgentDraft) => {
    setSaving(true);
    try {
      const updated = await updateAgent(agentId, {
        name: values.name,
        description: values.description,
        avatarUrl: values.avatarUrl,
        revision: agent?.revision ?? '0'
      });
      const result = await saveDraft(agentId, {
        revision: updated.revision,
        systemPrompt: values.systemPrompt,
        welcomeMessage: values.welcomeMessage,
        modelConfigId: values.modelConfigId || null,
        temperature: values.temperature,
        topP: values.topP,
        maxTokens: values.maxTokens,
        historyTurns: values.historyTurns
      });
      setAgent(updated);
      setDraft({ ...draft, ...result });
      form.setFieldsValue({ revision: result.revision });
      message.success('配置已保存');
    } finally {
      setSaving(false);
    }
  };
  const openResources = async (type: 'plugins' | 'knowledge-bases' | 'workflows') => {
    const bindings = await getBindings(agentId, type);
    setSelectedResources(bindings.map((item: any) => String(type === 'plugins' ? item.pluginId : item.resourceId)));
    const options = type === 'plugins'
      ? (await getPlugins()).list ?? []
      : type === 'workflows' ? (await getWorkflows()).list ?? [] : (await getKnowledgeBases()).list ?? [];
    setResourceOptions(options);
    setResourceType(type);
  };
  const saveResources = async () => {
    if (!resourceType) return;
    try {
      if (resourceType === 'plugins') {
        await savePluginBindings(agentId, selectedResources.map((pluginId, sortOrder) => ({ pluginId, enabled: true, sortOrder })));
      } else if (resourceType === 'workflows') {
        await saveWorkflowBindings(agentId, selectedResources.map((workflowId) => ({ workflowId, enabled: true })));
      } else {
        await saveKnowledgeBindings(agentId, selectedResources.map((knowledgeBaseId) => ({ knowledgeBaseId, enabled: true, topK: 5, scoreThreshold: 0.1 })));
      }
      setResources((current) => ({ ...current, [resourceType]: selectedResources.length }));
      const selectedNames = resourceOptions
        .filter((item) => selectedResources.includes('id' in item ? String(item.id) : 'workflowId' in item ? String(item.workflowId) : String(item.kbId)))
        .map((item) => item.name);
      setResourceNames((current) => ({ ...current, [resourceType]: selectedNames }));
      setResourceType(undefined);
      message.success('资源绑定已保存');
    } catch {
      message.error('资源绑定保存失败，请检查资源状态后重试');
    }
  };
  const publish = async () => {
    setPublishing(true);
    try {
      const result = await publishAgent(agentId, agent?.revision ?? '0');
      setAgent((current) =>
        current
          ? { ...current, status: 'PUBLISHED', publishedVersionId: result.versionId }
          : current
      );
      message.success('Agent 已发布');
    } finally {
      setPublishing(false);
    }
  };
  const sendPreview = async () => {
    const content = previewText.trim();
    if (!content || previewRunning) return;
    let values: AgentInput & AgentDraft;
    try {
      values = await form.validateFields();
      await save(values);
    } catch (error) {
      if (error && typeof error === 'object' && 'errorFields' in error) return;
      setPreviewError(error instanceof Error ? error.message : '保存草稿失败，无法预览');
      return;
    }
    setPreviewText('');
    setPreviewError(null);
    setPreviewMessages((current) => [...current, { role: 'user', content }, { role: 'assistant', content: '' }]);
    setPreviewRunning(true);
    const removePendingAssistant = () => {
      setPreviewMessages((current) => {
        const last = current[current.length - 1];
        return last?.role === 'assistant' && !last.content ? current.slice(0, -1) : current;
      });
    };
    try {
      await streamChat(
        { agentId, content, isPreview: true, ...(previewConversationId ? { conversationId: previewConversationId } : {}) },
        {
          onStart: (data) => setPreviewConversationId(data.conversationId),
          onToken: (data) => setPreviewMessages((current) => current.map((item, index) => index === current.length - 1 ? { ...item, content: item.content + data.text } : item)),
          onError: (error) => {
            removePendingAssistant();
            setPreviewError(error.message);
          }
        }
      );
    } catch (error) {
      removePendingAssistant();
      setPreviewError(error instanceof Error ? error.message : '预览请求失败');
    } finally {
      setPreviewRunning(false);
    }
  };
  if (loading) return <Spin />;
  return (
    <Layout.Content className={`agent-edit${previewOpen ? ' agent-edit-preview-open' : ''}`}>
      <Space direction="vertical" size={22} style={{ width: '100%' }}>
        <Space>
          <Button onClick={() => navigate('/app/agents')}>返回</Button>
          <Typography.Title level={2} style={{ margin: 0 }}>
            配置 Agent
          </Typography.Title>
          {agent?.status === 'PUBLISHED' && <Tag color="green">已发布</Tag>}
          <Button onClick={() => setPreviewOpen((current) => !current)}>
            预览调试
          </Button>
        </Space>
        <Form form={form} layout="vertical" onFinish={save}>
          <Row className={previewOpen ? 'agent-edit-grid-preview' : undefined} gutter={[20, 20]}>
            <Col xs={24} lg={14}>
              <Card title="基础设置">
                <Form.Item name="name" label="名称" rules={[{ required: true }]}>
                  <Input maxLength={100} />
                </Form.Item>
                <Form.Item name="description" label="描述">
                  <Input.TextArea rows={3} />
                </Form.Item>
                <Form.Item name="systemPrompt" label="System Prompt">
                  <Input.TextArea rows={8} placeholder="定义 Agent 的角色、语气和行为边界" />
                </Form.Item>
                <Form.Item name="welcomeMessage" label="欢迎语">
                  <Input.TextArea rows={3} />
                </Form.Item>
              </Card>
            </Col>
            <Col xs={24} lg={10}>
              <Card title="模型参数">
                <Form.Item name="modelConfigId" label="模型配置">
                  <Select
                    allowClear
                    placeholder="选择已启用的模型配置"
                    options={models.filter((model) => model.modelType === 'chat').map((model) => ({
                      value: model.id,
                      label: `${model.name} · ${model.modelName}`
                    }))}
                  />
                </Form.Item>
                <Row gutter={12}>
                  <Col span={12}>
                    <Form.Item name="temperature" label="Temperature">
                      <InputNumber min={0} max={2} step={0.1} style={{ width: '100%' }} />
                    </Form.Item>
                  </Col>
                  <Col span={12}>
                    <Form.Item name="topP" label="Top P">
                      <InputNumber min={0.01} max={1} step={0.05} style={{ width: '100%' }} />
                    </Form.Item>
                  </Col>
                </Row>
                <Row gutter={12}>
                  <Col span={12}>
                    <Form.Item name="maxTokens" label="最大 Token">
                      <InputNumber min={1} style={{ width: '100%' }} />
                    </Form.Item>
                  </Col>
                  <Col span={12}>
                    <Form.Item name="historyTurns" label="历史轮数">
                      <InputNumber min={0} style={{ width: '100%' }} />
                    </Form.Item>
                  </Col>
                </Row>
              </Card>
              <div className="resource-grid">
                <Card size="small" title="知识库">
                  <Typography.Text type="secondary">
                    {resourceNames['knowledge-bases'].length ? resourceNames['knowledge-bases'].join('、') : '暂未绑定'}
                  </Typography.Text>
                  <Button type="link" onClick={() => void openResources('knowledge-bases')}>
                    管理绑定
                  </Button>
                </Card>
                <Card size="small" title="插件">
                  <Typography.Text type="secondary">{resourceNames.plugins.length ? resourceNames.plugins.join('、') : '暂未绑定'}</Typography.Text>
                  <Button type="link" onClick={() => void openResources('plugins')}>
                    管理绑定
                  </Button>
                </Card>
                <Card size="small" title="工作流">
                  <Typography.Text type="secondary">
                    {resourceNames.workflows.length ? resourceNames.workflows.join('、') : '暂未绑定'}
                  </Typography.Text>
                  <Button type="link" onClick={() => void openResources('workflows')}>
                    管理绑定
                  </Button>
                </Card>
              </div>
            </Col>
            {previewOpen && (
              <Col className="agent-preview-column" xs={24} lg={7}>
                <Card
                  title="预览与调试"
                  extra={(
                    <Space size={4}>
                      <Tag color="blue">草稿</Tag>
                      <Button
                        type="text"
                        icon={<CloseOutlined />}
                        aria-label="关闭预览与调试"
                        onClick={() => setPreviewOpen(false)}
                      />
                    </Space>
                  )}
                  style={{ height: '100%' }}
                  bodyStyle={{ display: 'flex', flexDirection: 'column', height: 'calc(100% - 57px)' }}
                >
                  <div style={{ flex: 1, minHeight: 320, overflowY: 'auto', padding: 12, background: '#fafafa' }}>
                    {previewMessages.length === 0 && <Typography.Text type="secondary">保存草稿后，在这里测试 Agent 效果</Typography.Text>}
                    {previewMessages.map((item, index) => (
                      <div key={index} style={{ marginBottom: 10, textAlign: item.role === 'user' ? 'right' : 'left' }}>
                        <Typography.Text>{item.content || (previewRunning ? '生成中...' : '')}</Typography.Text>
                      </div>
                    ))}
                  </div>
                  {previewError && <Typography.Text type="danger">{previewError}</Typography.Text>}
                  <Space.Compact style={{ width: '100%', marginTop: 12 }}>
                    <Input value={previewText} onChange={(event) => setPreviewText(event.target.value)} onPressEnter={() => void sendPreview()} placeholder="输入消息测试草稿" disabled={previewRunning} />
                    <Button type="primary" onClick={() => void sendPreview()} loading={previewRunning}>发送</Button>
                  </Space.Compact>
                </Card>
              </Col>
            )}
          </Row>
          <div className="agent-edit-actions">
            <Button onClick={() => navigate('/app/agents')}>取消</Button>
            <Space>
              <Button type="primary" htmlType="submit" loading={saving}>
                保存配置
              </Button>
              <Button
                onClick={() => void publish()}
                loading={publishing}
                disabled={!agent || agent.status === 'PUBLISHED'}
              >
                发布 Agent
              </Button>
            </Space>
          </div>
        </Form>
      </Space>
      <Modal
        title={resourceType === 'plugins' ? '绑定插件' : resourceType === 'knowledge-bases' ? '绑定知识库' : '绑定工作流'}
        open={Boolean(resourceType)}
        onCancel={() => setResourceType(undefined)}
        onOk={() => void saveResources()}
        okText="保存绑定"
        cancelText="取消"
      >
        <Select
          mode="multiple"
          value={selectedResources}
          onChange={setSelectedResources}
          options={resourceOptions.map((item) => 'id' in item
            ? { value: String(item.id), label: `${item.name} · ${item.code}` }
            : 'workflowId' in item
              ? { value: String(item.workflowId), label: `${item.name} · ${item.code}` }
              : { value: String(item.kbId), label: item.name })}
          placeholder="选择可用资源"
          style={{ width: '100%' }}
          optionFilterProp="label"
        />
      </Modal>
    </Layout.Content>
  );
}
