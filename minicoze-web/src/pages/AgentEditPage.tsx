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
  const [resourceType, setResourceType] = useState<'plugins' | 'knowledge-bases' | 'workflows'>();
  const [resourceOptions, setResourceOptions] = useState<Array<PluginOption | KnowledgeBaseOption | WorkflowOption>>([]);
  const [selectedResources, setSelectedResources] = useState<string[]>([]);
  const [loading, setLoading] = useState(true);
  const [saving, setSaving] = useState(false);
  const [publishing, setPublishing] = useState(false);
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
      })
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
  if (loading) return <Spin />;
  return (
    <Layout.Content className="agent-edit">
      <Space direction="vertical" size={22} style={{ width: '100%' }}>
        <Space>
          <Button onClick={() => navigate('/app/agents')}>返回</Button>
          <Typography.Title level={2} style={{ margin: 0 }}>
            配置 Agent
          </Typography.Title>
          {agent?.status === 'PUBLISHED' && <Tag color="green">已发布</Tag>}
        </Space>
        <Form form={form} layout="vertical" onFinish={save}>
          <Row gutter={[20, 20]}>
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
                    options={models.map((model) => ({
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
                    已绑定 {resources['knowledge-bases']} 个
                  </Typography.Text>
                  <Button type="link" onClick={() => void openResources('knowledge-bases')}>
                    管理绑定
                  </Button>
                </Card>
                <Card size="small" title="插件">
                  <Typography.Text type="secondary">已绑定 {resources.plugins} 个</Typography.Text>
                  <Button type="link" onClick={() => void openResources('plugins')}>
                    管理绑定
                  </Button>
                </Card>
                <Card size="small" title="工作流">
                  <Typography.Text type="secondary">
                    已绑定 {resources.workflows} 个
                  </Typography.Text>
                  <Button type="link" onClick={() => void openResources('workflows')}>
                    管理绑定
                  </Button>
                </Card>
              </div>
            </Col>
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
