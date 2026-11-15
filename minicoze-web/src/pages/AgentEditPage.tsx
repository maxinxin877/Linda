import { useCallback, useEffect, useState } from 'react';
import {
  Button,
  Card,
  Col,
  Form,
  Input,
  InputNumber,
  Layout,
  Modal,
  Radio,
  Tooltip,
  Row,
  Select,
  Space,
  Tag,
  Typography
} from 'antd';
import { useNavigate, useParams } from 'react-router-dom';
import { streamChat } from '../api/chat';
import { message } from '@/utils/message';
import LoadingState from '@/components/status/LoadingState';
import KnowledgeBindingDrawer from '@/components/KnowledgeBindingDrawer';
import AgentPreviewPanel from '@/components/chat/AgentPreviewPanel';
import { isKnowledgeTool, type PreviewMessage } from '@/components/chat/previewTypes';
import { toPreviewMessages } from '@/components/chat/previewHistory';
import { getConversationMessages } from '@/api/conversations';
import { ApiError } from '@/utils/request';
import { readPreviewConversationId, writePreviewConversationId } from '@/utils/previewConversation';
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
  savePluginBindings,
  saveWorkflowBindings,
  updateAgent,
  type AgentDraft,
  type AgentInput,
  type AgentItem,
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
  const [bindingOpen, setBindingOpen] = useState(false);
  const [resourceNames, setResourceNames] = useState({ plugins: [] as string[], 'knowledge-bases': [] as string[], workflows: [] as string[] });
  const [resourceType, setResourceType] = useState<'plugins' | 'workflows'>();
  const [resourceOptions, setResourceOptions] = useState<Array<PluginOption | WorkflowOption>>([]);
  const [selectedResources, setSelectedResources] = useState<string[]>([]);
  const [loading, setLoading] = useState(true);
  const [saving, setSaving] = useState(false);
  const [publishing, setPublishing] = useState(false);
  const [previewOpen, setPreviewOpen] = useState(true);
  const [previewText, setPreviewText] = useState('');
  const [previewMessages, setPreviewMessages] = useState<PreviewMessage[]>([]);
  const [previewConversationId, setPreviewConversationId] = useState<string>();
  const [previewRunning, setPreviewRunning] = useState(false);
  const [previewError, setPreviewError] = useState<string | null>(null);
  /**
   * 是否已有可用的草稿。
   *
   * 预览走的是「先保存草稿、再流式调用」，没有草稿时发送必然失败。
   * 用它把发送按钮提前禁用，比让用户点一次再看报错更直接。
   */
  const [previewReady, setPreviewReady] = useState(false);
  /** 正在按本地记录的 conversationId 拉历史；期间面板显示加载态而不是空状态 */
  const [previewRestoring, setPreviewRestoring] = useState(false);
  const [form] = Form.useForm();
  /** 拉取各类资源绑定的展示名称（知识库/插件/工作流） */
  const loadResourceNames = useCallback(async () => {
    const [p, k, w] = await Promise.all([
      getBindings(agentId, 'plugins'),
      getBindings(agentId, 'knowledge-bases'),
      getBindings(agentId, 'workflows')
    ]);
    const [plugins, knowledgeBases, workflows] = await Promise.all([
      getPlugins(),
      getKnowledgeBases(),
      getWorkflows()
    ]);
    const pluginMap = new Map(plugins.list.map((item) => [String(item.id), item.name]));
    const kbMap = new Map(knowledgeBases.list.map((item) => [String(item.kbId), item.name]));
    const workflowMap = new Map(workflows.list.map((item) => [String(item.workflowId), item.name]));
    setResourceNames({
      plugins: p.map((item: any) => pluginMap.get(String(item.pluginId))).filter(Boolean) as string[],
      'knowledge-bases': k.map((item: any) => kbMap.get(String(item.resourceId))).filter(Boolean) as string[],
      workflows: w.map((item: any) => workflowMap.get(String(item.resourceId))).filter(Boolean) as string[]
    });
  }, [agentId]);

  const renderResourceNames = (names: string[]) => names.length > 0 ? (
    <Space wrap size={[4, 4]} className="agent-resource-tags">
      {names.slice(0, 3).map((name) => <Tag key={name}>{name}</Tag>)}
      {names.length > 3 && (
        <Tooltip title={names.slice(3).join('、')}>
          <Tag>+{names.length - 3}</Tag>
        </Tooltip>
      )}
    </Space>
  ) : <Typography.Text type="secondary">暂未绑定</Typography.Text>;
  useEffect(() => {
    void Promise.all([
      getAgent(agentId),
      getDraft(agentId),
      getModelConfigs()
    ])
      .then(([a, d, modelPage]) => {
        setAgent(a);
        setDraft(d);
        // 已有草稿（含模型与提示词）才允许直接预览
        setPreviewReady(Boolean(d && (d.modelConfigId !== undefined || d.systemPrompt !== undefined)));
        setModels(modelPage.items ?? modelPage.list ?? []);
        form.setFieldsValue({
          ...a,
          ...d,
          temperature: d.temperature ?? 0.7,
          topP: d.topP ?? 1,
          maxTokens: d.maxTokens ?? 1024,
          historyTurns: d.historyTurns ?? 10
        });
        void loadResourceNames()
          .catch(() => message.error('资源名称加载失败，请刷新后重试'));
      })
      .catch(() => message.error('Agent 配置加载失败，请刷新后重试'))
      .finally(() => setLoading(false));
  }, [agentId, form, loadResourceNames]);

  /**
   * 恢复上次的预览会话。
   *
   * 预览会话不出现在会话列表里（后端 is_preview=TRUE 被过滤掉），
   * 所以这里直接用本地记住的 conversationId 去拉历史消息。
   * 依赖 loading：放在配置加载完之后再拉，避免和首屏渲染抢顺序。
   */
  useEffect(() => {
    if (loading || !agentId) return;
    const saved = readPreviewConversationId(agentId);
    if (!saved) return;

    let cancelled = false;
    setPreviewRestoring(true);
    void getConversationMessages(saved, { limit: 100 })
      .then((page) => {
        if (cancelled) return;
        const restored = toPreviewMessages(page.list ?? []);
        setPreviewConversationId(saved);
        setPreviewMessages(restored);
      })
      .catch((error: unknown) => {
        if (cancelled) return;
        // 会话被彻底删除或归属变了：本地这条 id 已经作废，清掉并退回空白，
        // 否则每次进页面都会重复一次失败请求
        if (error instanceof ApiError && error.code === 40400) {
          writePreviewConversationId(agentId, undefined);
          return;
        }
        message.error('预览历史加载失败，可点「清空」重新开始对话');
      })
      .finally(() => {
        if (!cancelled) setPreviewRestoring(false);
      });
    return () => {
      cancelled = true;
    };
  }, [agentId, loading]);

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
      setPreviewReady(true);
      form.setFieldsValue({ revision: result.revision });
      message.success('配置已保存');
    } finally {
      setSaving(false);
    }
  };
  /** 打开插件/工作流绑定弹窗。知识库绑定走独立的 KnowledgeBindingDrawer（带召回调参） */
  const openResources = async (type: 'plugins' | 'workflows') => {
    const bindings = await getBindings(agentId, type);
    setSelectedResources(bindings.map((item: any) => String(type === 'plugins' ? item.pluginId : item.resourceId)));
    const options = type === 'plugins'
      ? (await getPlugins()).list ?? []
      : (await getWorkflows()).list ?? [];
    setResourceOptions(options);
    setResourceType(type);
  };
  const saveResources = async () => {
    if (!resourceType) return;
    try {
      if (resourceType === 'plugins') {
        await savePluginBindings(agentId, selectedResources.map((pluginId, sortOrder) => ({ pluginId, enabled: true, sortOrder })));
      } else {
        await saveWorkflowBindings(agentId, selectedResources.map((workflowId) => ({ workflowId, enabled: true })));
      }
      const selectedNames = resourceOptions
        .filter((item) => selectedResources.includes('id' in item ? String(item.id) : String(item.workflowId)))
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
    setPreviewMessages((current) => [
      ...current,
      { role: 'user', content },
      { role: 'assistant', content: '', status: 'streaming', reasoning: '', toolCalls: [], references: [] }
    ]);
    setPreviewRunning(true);

    /** 只改最后一条助手消息；流式期间所有事件都落在它身上 */
    const patchLastAssistant = (updater: (message: PreviewMessage) => PreviewMessage) => {
      setPreviewMessages((current) =>
        current.map((item, index) => (index === current.length - 1 ? updater(item) : item))
      );
    };

    try {
      await streamChat(
        { agentId, content, isPreview: true, ...(previewConversationId ? { conversationId: previewConversationId } : {}) },
        {
          // 第 1 类：会话建立。记住 conversationId，下一轮接着用；
          // 同时写进 localStorage —— 预览会话不在会话列表里，这是离开页面后
          // 唯一能找回来路的信息
          onStart: (data) => {
            setPreviewConversationId(data.conversationId);
            writePreviewConversationId(agentId, data.conversationId);
          },

          // 第 2 类：token。reasoning 为真时进思考过程，否则进正文。
          // 两者走同一个事件是后端的既定协议，不要合并成一段文本
          onToken: (data) =>
            patchLastAssistant((item) =>
              data.reasoning
                ? { ...item, reasoning: (item.reasoning ?? '') + data.text }
                : { ...item, content: item.content + data.text }
            ),

          // 第 3 类：工具开始调用。先在气泡里挂一张「进行中」的卡
          onToolCall: (data) =>
            patchLastAssistant((item) => ({
              ...item,
              toolCalls: [
                ...(item.toolCalls ?? []),
                {
                  toolCallId: data.toolCallId,
                  toolName: data.toolName,
                  arguments: data.arguments,
                  status: 'RUNNING'
                }
              ]
            })),

          // 第 4 类：工具返回。按 toolCallId 回填同一张卡
          onToolResult: (data) =>
            patchLastAssistant((item) => ({
              ...item,
              toolCalls: (item.toolCalls ?? []).map((tool) =>
                tool.toolCallId === data.toolCallId
                  ? {
                      ...tool,
                      status: data.status,
                      output: data.output,
                      error: data.error,
                      durationMs: data.durationMs
                    }
                  : tool
              )
            })),

          // 第 5 类：知识库命中片段。
          // reference 帧不带 toolCallId，所以挂到最近一次知识库检索上；
          // 找不到就把它们留在消息级，由气泡底层单独展示，引用不能丢
          onReference: (data) =>
            patchLastAssistant((item) => {
              const list = item.toolCalls ?? [];
              let target = -1;
              for (let index = list.length - 1; index >= 0; index -= 1) {
                if (isKnowledgeTool(list[index].toolName)) {
                  target = index;
                  break;
                }
              }
              const reference = {
                chunkId: data.chunkId,
                documentName: data.documentName,
                score: data.score
              };
              if (target === -1) {
                return { ...item, references: [...(item.references ?? []), reference] };
              }
              return {
                ...item,
                toolCalls: list.map((tool, index) =>
                  index === target
                    ? { ...tool, references: [...(tool.references ?? []), reference] }
                    : tool
                )
              };
            }),

          // 第 6 类：结束。补上用量，状态转 completed
          //
          // 字段要与对话页保持一致（model / prompt / completion / reasoning / total / duration）。
          // 此前只填了 durationMs + totalTokens，导致预览底部只有「39.4s 25002 tokens」，
          // 而对话页能显示完整六项 —— 同一个模型同一轮，两个界面信息量不同，用户会以为算错了。
          onDone: (data) =>
            patchLastAssistant((item) => ({
              ...item,
              status: 'completed',
              usage: {
                model: data.model,
                promptTokens: data.promptTokens,
                completionTokens: data.completionTokens,
                reasoningTokens: data.reasoningTokens,
                totalTokens: data.totalTokens,
                durationMs: data.durationMs
              }
            })),

          // 第 7 类：错误。气泡保留（前面可能已有部分输出），只标记失败
          onError: (streamError) => {
            patchLastAssistant((item) => ({ ...item, status: 'error' }));
            setPreviewError(streamError.message);
          }
        }
      );
    } catch (error) {
      patchLastAssistant((item) => ({ ...item, status: 'error' }));
      setPreviewError(error instanceof Error ? error.message : '预览请求失败');
    } finally {
      setPreviewRunning(false);
      // 兜底：中断不发 done，靠流结束感知，这里把悬挂的流式状态收掉
      setPreviewMessages((current) =>
        current.map((item, index) =>
          index === current.length - 1 && item.status === 'streaming'
            ? { ...item, status: 'completed' }
            : item
        )
      );
    }
  };
  if (loading) return <LoadingState mode="page" />;
  return (
    <Layout.Content className={`agent-edit${previewOpen ? ' agent-edit-preview-open' : ''}`}>
      <Space direction="vertical" size={22} style={{ width: '100%' }}>
        <Space>
          <Button onClick={() => navigate('/app/agents')}>返回</Button>
          <Typography.Title level={2} style={{ margin: 0 }}>
            配置 Agent
          </Typography.Title>
          <Radio.Group value="single" optionType="button" buttonStyle="solid" size="small">
            <Radio.Button value="single">单 Agent</Radio.Button>
            <Tooltip title="多 Agent 功能暂未实现">
              <Radio.Button value="multi" disabled>多 Agent</Radio.Button>
            </Tooltip>
          </Radio.Group>
          {agent?.status === 'PUBLISHED' && <Tag color="green">已发布</Tag>}
          {agent?.status !== 'PUBLISHED' && <Tag>草稿</Tag>}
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
              <Card className="agent-model-card" title="模型参数">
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
                <Card size="small" className="agent-resource-card" title={<span className="agent-resource-title"><span>知识库</span><Typography.Text type="secondary">已绑定 {resourceNames['knowledge-bases'].length} 个</Typography.Text></span>}>
                  {renderResourceNames(resourceNames['knowledge-bases'])}
                  <Button type="link" onClick={() => setBindingOpen(true)}>
                    管理绑定
                  </Button>
                </Card>
                <Card size="small" className="agent-resource-card" title={<span className="agent-resource-title"><span>插件</span><Typography.Text type="secondary">已绑定 {resourceNames.plugins.length} 个</Typography.Text></span>}>
                  {renderResourceNames(resourceNames.plugins)}
                  <Button type="link" onClick={() => void openResources('plugins')}>
                    管理绑定
                  </Button>
                </Card>
                <Card size="small" className="agent-resource-card" title={<span className="agent-resource-title"><span>工作流</span><Typography.Text type="secondary">已绑定 {resourceNames.workflows.length} 个</Typography.Text></span>}>
                  {renderResourceNames(resourceNames.workflows)}
                  <Button type="link" onClick={() => void openResources('workflows')}>
                    管理绑定
                  </Button>
                </Card>
              </div>
            </Col>
            {previewOpen && (
              <Col className="agent-preview-column" xs={24} lg={7}>
                <AgentPreviewPanel
                  agentName={agent?.name}
                  messages={previewMessages}
                  input={previewText}
                  running={previewRunning}
                  restoring={previewRestoring}
                  error={previewError}
                  saved={previewReady}
                  onInputChange={setPreviewText}
                  onSend={() => void sendPreview()}
                  onReset={() => {
                    // 「清空」= 开始一段新的预览会话：先丢掉旧 id，
                    // 否则下次进页面又会把刚清掉的历史拉回来。
                    // 旧会话在后端保留（不出现在列表里，也不占用户视野），不需要删。
                    writePreviewConversationId(agentId, undefined);
                    setPreviewMessages([]);
                    setPreviewConversationId(undefined);
                    setPreviewError(null);
                  }}
                  onClose={() => setPreviewOpen(false)}
                />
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

        {/* 知识库绑定抽屉：后端 PUT /agents/{id}/knowledge-bases 是全量覆盖语义 */}
        <KnowledgeBindingDrawer
          agentId={agentId}
          open={bindingOpen}
          onClose={() => setBindingOpen(false)}
          onSaved={() => {
            void loadResourceNames().catch(() => message.error('资源名称刷新失败，请刷新后重试'));
          }}
        />
      </Space>
      <Modal
        title={resourceType === 'plugins' ? '绑定插件' : '绑定工作流'}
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
            : { value: String(item.workflowId), label: `${item.name} · ${item.code}` })}
          placeholder="选择可用资源"
          style={{ width: '100%' }}
          optionFilterProp="label"
        />
      </Modal>
    </Layout.Content>
  );
}
