import { useCallback, useEffect, useRef, useState, type PointerEvent as ReactPointerEvent } from 'react';
import {
  App,
  Button,
  Card,
  Col,
  Form,
  Input,
  InputNumber,
  Layout,
  Modal,
  Tooltip,
  Row,
  Select,
  Slider,
  Space,
  Switch,
  Tag,
  Typography
} from 'antd';
import { ApiOutlined, AppstoreOutlined, ArrowLeftOutlined, CloseOutlined, DatabaseOutlined, DeleteOutlined, DownOutlined, EditOutlined, ExpandOutlined, ExperimentOutlined, EyeInvisibleOutlined, EyeOutlined, HddOutlined, PartitionOutlined, PlusOutlined, QuestionCircleOutlined, ReloadOutlined, RobotOutlined, SettingOutlined } from '@ant-design/icons';
import { useNavigate, useParams } from 'react-router-dom';
import { streamChat } from '../api/chat';
import { message } from '@/utils/message';
import LoadingState from '@/components/status/LoadingState';
import KnowledgeBindingDrawer from '@/components/KnowledgeBindingDrawer';
import AgentPreviewPanel from '@/components/chat/AgentPreviewPanel';
import { isKnowledgeTool, type PreviewMessage } from '@/components/chat/previewTypes';
import { toPreviewMessages } from '@/components/chat/previewHistory';
import { getConversationMessages, purgePreviewConversation } from '@/api/conversations';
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
  saveAgentConfiguration,
  savePluginBindings,
  saveWorkflowBindings,
  type AgentDraft,
  type AgentInput,
  type AgentItem,
  type ModelConfig,
  type PluginOption,
  type WorkflowOption
} from '../api/agents';

type EditableResourceBinding = {
  enabled: boolean;
  configJson?: Record<string, unknown> | null;
};
type ExistingResourceBinding = {
  pluginId?: string;
  resourceId?: string;
  enabled?: boolean;
  configJson?: Record<string, unknown> | null;
};

export default function AgentEditPage() {
  const { agentId = '' } = useParams();
  const navigate = useNavigate();
  const [agent, setAgent] = useState<AgentItem>();
  const [models, setModels] = useState<ModelConfig[]>([]);
  const [bindingOpen, setBindingOpen] = useState(false);
  const [resourceNames, setResourceNames] = useState({ plugins: [] as string[], 'knowledge-bases': [] as string[], workflows: [] as string[] });
  const [resourceType, setResourceType] = useState<'plugins' | 'workflows'>();
  const [resourceOptions, setResourceOptions] = useState<Array<PluginOption | WorkflowOption>>([]);
  const [selectedResources, setSelectedResources] = useState<string[]>([]);
  const [initialResources, setInitialResources] = useState<string[]>([]);
  const [resourceBindingSettings, setResourceBindingSettings] = useState<Record<string, EditableResourceBinding>>({});
  const [initialResourceBindingSettings, setInitialResourceBindingSettings] = useState<Record<string, EditableResourceBinding>>({});
  const [resourceLoading, setResourceLoading] = useState(false);
  const [resourceBindingsLoading, setResourceBindingsLoading] = useState(false);
  const [resourceLoadError, setResourceLoadError] = useState(false);
  const [resourceInitialLoadFailed, setResourceInitialLoadFailed] = useState(false);
  const [resourceSaving, setResourceSaving] = useState(false);
  const resourceRequestId = useRef(0);
  const [loading, setLoading] = useState(true);
  const [publicationStateLoaded, setPublicationStateLoaded] = useState(false);
  const [hasUnsavedChanges, setHasUnsavedChanges] = useState(false);
  const [saving, setSaving] = useState(false);
  const [publishing, setPublishing] = useState(false);
  const [previewOpen, setPreviewOpen] = useState(true);
  const [workspaceRatio, setWorkspaceRatio] = useState(() => {
    const stored = Number(window.localStorage.getItem('lingda-agent-workspace-ratio'));
    return Number.isFinite(stored) && stored >= 45 && stored <= 70 ? stored : 52;
  });
  const workspaceRef = useRef<HTMLDivElement>(null);
  const [workspaceResizing, setWorkspaceResizing] = useState(false);
  const [composerHeight, setComposerHeight] = useState(() => {
    const stored = Number(window.localStorage.getItem('lingda-agent-composer-height'));
    return Number.isFinite(stored) && stored >= 58 && stored <= 400 ? stored : 128;
  });
  const [modeSelectOpen, setModeSelectOpen] = useState(false);
  const [expandedTextField, setExpandedTextField] = useState<'systemPrompt' | 'welcomeMessage' | null>(null);
  const [expandedTextDrafts, setExpandedTextDrafts] = useState({ systemPrompt: '', welcomeMessage: '' });
  const { modal } = App.useApp();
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
  const formAgentName = Form.useWatch('name', form);
  const systemPrompt = Form.useWatch('systemPrompt', form);
  const welcomeMessage = Form.useWatch('welcomeMessage', form);
  const expandedTextLabel = expandedTextField === 'systemPrompt' ? 'System Prompt' : '欢迎语';
  const expandedTextValue = expandedTextField ? expandedTextDrafts[expandedTextField] : '';
  const openExpandedText = (field: 'systemPrompt' | 'welcomeMessage') => {
    setExpandedTextDrafts((current) => ({ ...current, [field]: form.getFieldValue(field) ?? '' }));
    setExpandedTextField(field);
  };
  const closeExpandedText = (discard = false) => {
    if (!expandedTextField) return;
    const original = form.getFieldValue(expandedTextField) ?? '';
    if (!discard && expandedTextDrafts[expandedTextField] !== original) {
      modal.confirm({
        title: '放弃本次修改？',
        content: '当前编辑内容尚未应用到配置，关闭后将丢失本次修改。',
        okText: '放弃修改',
        cancelText: '继续编辑',
        centered: true,
        onOk: () => setExpandedTextField(null)
      });
      return;
    }
    setExpandedTextField(null);
  };
  const applyExpandedText = () => {
    if (!expandedTextField) return;
    form.setFieldsValue({ [expandedTextField]: expandedTextDrafts[expandedTextField] });
    setExpandedTextField(null);
  };
  const updateWorkspaceRatio = (clientX: number) => {
    const workspace = workspaceRef.current;
    if (!workspace) return;
    const rect = workspace.getBoundingClientRect();
    const available = rect.width - 8;
    const minLeft = 420;
    const minRight = 380;
    const minRatio = Math.max(45, (minLeft / available) * 100);
    const maxRatio = Math.min(70, ((available - minRight) / available) * 100);
    const next = Math.min(maxRatio, Math.max(minRatio, ((clientX - rect.left) / available) * 100));
    setWorkspaceRatio(next);
    window.localStorage.setItem('lingda-agent-workspace-ratio', String(next));
  };
  const startWorkspaceResize = (event: ReactPointerEvent<HTMLButtonElement>) => {
    if (!previewOpen) return;
    event.preventDefault();
    setWorkspaceResizing(true);
    event.currentTarget.setPointerCapture?.(event.pointerId);
    document.body.classList.add('agent-workspace-resizing');
    const handlePointerMove = (moveEvent: PointerEvent) => updateWorkspaceRatio(moveEvent.clientX);
    const stopResize = () => {
      setWorkspaceResizing(false);
      document.body.classList.remove('agent-workspace-resizing');
      window.removeEventListener('pointermove', handlePointerMove);
      window.removeEventListener('pointerup', stopResize);
      window.removeEventListener('pointercancel', stopResize);
    };
    window.addEventListener('pointermove', handlePointerMove);
    window.addEventListener('pointerup', stopResize);
    window.addEventListener('pointercancel', stopResize);
  };
  const startComposerResize = (event: ReactPointerEvent<HTMLButtonElement>) => {
    event.preventDefault();
    const composer = event.currentTarget.closest('.agent-preview__composer');
    const previewColumn = event.currentTarget.closest('.agent-preview-column');
    if (!composer || !previewColumn) return;
    const startY = event.clientY;
    const startHeight = composerHeight;
    const maxHeight = Math.max(58, previewColumn.getBoundingClientRect().height * 0.5);
    event.currentTarget.setPointerCapture?.(event.pointerId);
    document.body.classList.add('agent-composer-resizing');
    const handlePointerMove = (moveEvent: PointerEvent) => {
      const next = Math.min(maxHeight, Math.max(58, startHeight + startY - moveEvent.clientY));
      setComposerHeight(next);
      window.localStorage.setItem('lingda-agent-composer-height', String(Math.round(next)));
    };
    const stopResize = () => {
      document.body.classList.remove('agent-composer-resizing');
      window.removeEventListener('pointermove', handlePointerMove);
      window.removeEventListener('pointerup', stopResize);
      window.removeEventListener('pointercancel', stopResize);
    };
    window.addEventListener('pointermove', handlePointerMove);
    window.addEventListener('pointerup', stopResize);
    window.addEventListener('pointercancel', stopResize);
  };
  const resetWorkspaceRatio = () => {
    setWorkspaceRatio(52);
    window.localStorage.setItem('lingda-agent-workspace-ratio', '52');
  };
  const adjustWorkspaceRatio = (delta: number) => {
    const workspace = workspaceRef.current;
    if (!workspace) return;
    const rect = workspace.getBoundingClientRect();
    updateWorkspaceRatio(rect.left + (rect.width - 8) * ((workspaceRatio + delta) / 100));
  };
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
    <div className="agent-resource-list">
      {names.map((name) => (
        <div className="agent-resource-item" key={name}>
          <span className="agent-resource-item-icon"><AppstoreOutlined /></span>
          <Typography.Text className="agent-resource-item-name" ellipsis={{ tooltip: name }}>{name}</Typography.Text>
          <Tag className="agent-resource-bound">已绑定</Tag>
        </div>
      ))}
    </div>
  ) : <div className="agent-resource-empty">暂未绑定</div>;
  useEffect(() => {
    void Promise.all([
      getAgent(agentId),
      getDraft(agentId),
      getModelConfigs()
    ])
      .then(([a, d, modelPage]) => {
        // 草稿接口返回的是同一份 Agent revision；以它作为表单保存的版本基准。
        setAgent({ ...a, revision: d.revision });
        setPublicationStateLoaded(true);
        setHasUnsavedChanges(false);
        // 已有草稿（含模型与提示词）才允许直接预览
        setPreviewReady(Boolean(d && (d.modelConfigId !== undefined || d.systemPrompt !== undefined)));
        setModels(modelPage.items ?? modelPage.list ?? []);
        form.setFieldsValue({
          ...a,
          ...d,
          temperature: d.temperature ?? 0.7,
          topP: d.topP ?? 1,
          maxTokens: d.maxTokens ?? 1024,
          historyTurns: d.historyTurns ?? 10,
          // 未单独配置时展示运行时默认值，避免刷新后输入框看起来像丢失配置。
          toolCallLimit: d.toolCallLimit ?? 3,
          // 停用或不可见的视觉模型不会出现在 options 里，不能让 Select 把旧 id 当标签显示
          visionConfigId: (d.visionConfigId ?? null) && (modelPage.items ?? modelPage.list ?? [])
            .some((model) => model.modelType === 'vision' && model.id === d.visionConfigId)
            ? d.visionConfigId
            : null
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

  const save = async (values: AgentInput & AgentDraft, showMessage = true) => {
    if (saving) return;
    setSaving(true);
    try {
      if (!agent) return;
      const result = await saveAgentConfiguration(agentId, {
        revision: agent.revision,
        name: values.name,
        description: values.description,
        avatarUrl: values.avatarUrl,
        systemPrompt: values.systemPrompt,
        welcomeMessage: values.welcomeMessage,
        modelConfigId: values.modelConfigId || null,
        // 视觉模型：不选就不支持读图（对话侧据此决定注入视觉工具）
        visionConfigId: values.visionConfigId || null,
        temperature: values.temperature,
        topP: values.topP,
        maxTokens: values.maxTokens,
        historyTurns: values.historyTurns,
        // 轮数上限：留空走后端默认 3
        toolCallLimit: values.toolCallLimit
      });
      setAgent(result.agent);
      setHasUnsavedChanges(false);
      form.setFieldValue('visionConfigId', result.draft.visionConfigId ?? null);
      setPreviewReady(true);
      if (showMessage) {
        message.success(result.agent.revision === agent.revision ? '当前基础配置未发生变化' : '配置已保存');
      }
      return result;
    } finally {
      setSaving(false);
    }
  };
  /** 打开插件/工作流绑定弹窗。知识库绑定走独立的 KnowledgeBindingDrawer（带召回调参） */
  const openResources = async (type: 'plugins' | 'workflows') => {
    const requestId = ++resourceRequestId.current;
    setResourceType(type);
    setResourceLoading(true);
    setResourceBindingsLoading(true);
    setResourceLoadError(false);
    setResourceInitialLoadFailed(false);
    setResourceOptions([]);
    setSelectedResources([]);
    setInitialResources([]);
    setResourceBindingSettings({});
    setInitialResourceBindingSettings({});
    try {
      const [bindings, options] = await Promise.all([
        getBindings(agentId, type),
        type === 'plugins' ? getPlugins().then((result) => result.list ?? []) : getWorkflows().then((result) => result.list ?? [])
      ]);
      if (resourceRequestId.current !== requestId) return;
      const selectedBindings = (bindings as ExistingResourceBinding[]).map((item) => ({
        id: String(type === 'plugins' ? item.pluginId : item.resourceId),
        settings: { enabled: item.enabled !== false, configJson: item.configJson }
      }));
      const selected = selectedBindings.map((item) => item.id);
      const settings = Object.fromEntries(selectedBindings.map((item) => [item.id, item.settings]));
      setSelectedResources(selected);
      setInitialResources(selected);
      setResourceBindingSettings(settings);
      setInitialResourceBindingSettings(settings);
      setResourceOptions(options);
    } catch {
      if (resourceRequestId.current !== requestId) return;
      setResourceOptions([]);
      setSelectedResources([]);
      setInitialResources([]);
      setResourceBindingSettings({});
      setInitialResourceBindingSettings({});
      setResourceLoadError(true);
      setResourceInitialLoadFailed(true);
    } finally {
      if (resourceRequestId.current === requestId) {
        setResourceLoading(false);
        setResourceBindingsLoading(false);
      }
    }
  };
  const refreshResources = async () => {
    if (!resourceType) return;
    const type = resourceType;
    const requestId = ++resourceRequestId.current;
    setResourceLoading(true);
    setResourceLoadError(false);
    try {
      const options = type === 'plugins'
        ? (await getPlugins()).list ?? []
        : (await getWorkflows()).list ?? [];
      if (resourceRequestId.current !== requestId) return;
      setResourceOptions(options);
    } catch {
      if (resourceRequestId.current !== requestId) return;
      setResourceLoadError(true);
    } finally {
      if (resourceRequestId.current === requestId) setResourceLoading(false);
    }
  };
  const openResourceManagement = () => {
    window.open(resourceType === 'plugins' ? '/app/plugin' : '/app/workflow', '_blank', 'noopener,noreferrer');
  };
  const resourceId = (item: PluginOption | WorkflowOption) =>
    'id' in item ? String(item.id) : String(item.workflowId);
  const resourceLabel = resourceType === 'plugins' ? '插件' : '工作流';
  const hasResourceSettingsChanged = selectedResources.some((id) => {
    const current = resourceBindingSettings[id] ?? { enabled: true };
    const initial = initialResourceBindingSettings[id] ?? { enabled: true };
    return current.enabled !== initial.enabled
      || JSON.stringify(current.configJson ?? null) !== JSON.stringify(initial.configJson ?? null);
  });
  const resourceDirty = selectedResources.length !== initialResources.length
    || selectedResources.some((id, index) => id !== initialResources[index])
    || hasResourceSettingsChanged;
  const isDirty = hasUnsavedChanges || resourceDirty;
  const requestLeave = (target: string) => {
    if (!isDirty) {
      navigate(target);
      return;
    }
    modal.confirm({
      title: '放弃未保存修改？',
      content: '当前页面有尚未保存的配置，离开后这些修改将丢失。',
      okText: '放弃并离开',
      cancelText: '继续编辑',
      centered: true,
      onOk: () => navigate(target)
    });
  };
  useEffect(() => {
    const handleBeforeUnload = (event: BeforeUnloadEvent) => {
      if (!isDirty) return;
      event.preventDefault();
      event.returnValue = '';
    };
    window.addEventListener('beforeunload', handleBeforeUnload);
    return () => window.removeEventListener('beforeunload', handleBeforeUnload);
  }, [isDirty]);
  const allResourcesBound = resourceOptions.length > 0
    && resourceOptions.every((item) => selectedResources.includes(resourceId(item)));
  const availableResourceOptions = resourceOptions.filter((item) => !selectedResources.includes(resourceId(item)));
  const selectedResourceCount = selectedResources.length;
  const selectedResourceName = (id: string) => {
    const resource = resourceOptions.find((item) => resourceId(item) === id);
    return resource?.name ?? id;
  };
  const selectedResourceCode = (id: string) => {
    const resource = resourceOptions.find((item) => resourceId(item) === id);
    return resource?.code ?? '资源信息暂不可用';
  };
  const updateSelectedResources = (ids: string[]) => {
    setSelectedResources(ids);
    setResourceBindingSettings((current) => {
      const next = { ...current };
      ids.forEach((id) => {
        if (!next[id]) next[id] = { enabled: true };
      });
      return next;
    });
  };
  const updateResourceEnabled = (id: string, enabled: boolean) => {
    setResourceBindingSettings((current) => ({ ...current, [id]: { ...current[id], enabled } }));
  };
  const closeResources = () => {
    resourceRequestId.current += 1;
    setResourceType(undefined);
    setResourceLoading(false);
    setResourceBindingsLoading(false);
    setResourceOptions([]);
    setResourceLoadError(false);
    setResourceInitialLoadFailed(false);
  };
  const saveResources = async () => {
    if (!resourceType) return;
    setResourceSaving(true);
    try {
      let savedRevision: string | undefined;
      let bindingSaveResult: { revision: string; changed: boolean; hasUnpublishedChanges: boolean };
      if (resourceType === 'plugins') {
        bindingSaveResult = await savePluginBindings(agentId, selectedResources.map((pluginId, sortOrder) => ({
          pluginId,
          enabled: resourceBindingSettings[pluginId]?.enabled !== false,
          sortOrder,
          configJson: resourceBindingSettings[pluginId]?.configJson
        })));
        savedRevision = bindingSaveResult.revision;
      } else {
        bindingSaveResult = await saveWorkflowBindings(agentId, selectedResources.map((workflowId) => ({
          workflowId,
          enabled: resourceBindingSettings[workflowId]?.enabled !== false,
          configJson: resourceBindingSettings[workflowId]?.configJson
        })));
        savedRevision = bindingSaveResult.revision;
      }
      const selectedNames = resourceOptions
        .filter((item) => selectedResources.includes('id' in item ? String(item.id) : String(item.workflowId)))
        .map((item) => item.name);
      setResourceNames((current) => ({ ...current, [resourceType]: selectedNames }));
      setInitialResources(selectedResources);
      setInitialResourceBindingSettings(resourceBindingSettings);
      if (savedRevision) {
        setAgent((current) => current ? {
          ...current,
          revision: savedRevision,
          hasUnpublishedChanges: bindingSaveResult.hasUnpublishedChanges
        } : current);
      }
      closeResources();
      message.success(bindingSaveResult.changed === false ? '当前绑定未发生变化' : '绑定已保存到草稿，发布后生效');
    } catch {
      message.error('资源绑定保存失败，请检查资源状态后重试');
    } finally {
      setResourceSaving(false);
    }
  };
  const publish = async () => {
    setPublishing(true);
    try {
      if (!agent) return;
      const values = await form.validateFields();
      const revisionBeforeSave = agent.revision;
      const saved = await save(values as AgentInput & AgentDraft, false);
      if (saved?.agent.revision !== revisionBeforeSave) {
        message.success('配置已保存');
      }
      const savedAgent = saved?.agent;
      if (savedAgent?.publishedVersionId && savedAgent.hasUnpublishedChanges === false) {
        message.info('当前没有可发布的更新');
        return;
      }
      const revision = saved?.agent.revision ?? agent.revision;
      const result = await publishAgent(agentId, revision);
      setAgent((current) =>
        current
          ? {
              ...current,
              status: 'PUBLISHED',
              publishedVersionId: result.versionId,
              revision: result.revision,
              hasUnpublishedChanges: false
            }
          : current
      );
      setHasUnsavedChanges(false);
      message.success('Agent 已发布');
    } finally {
      setPublishing(false);
    }
  };

  /**
   * 「清空」预览：先真的删掉后端那条预览会话，再清前端状态。
   *
   * 顺序不能反。以前只清前端、不删后端，理由是「预览会话不出现在列表里，
   * 不占用户视野」。但清理任务只处理进了回收站的会话（deleted_at IS NOT NULL），
   * 预览会话从没进过回收站，于是每清一次就在库里留一份永久死数据。
   *
   * 也不走回收站：回收站查询不排除 is_preview，删进去会变成用户可见的脏数据。
   * 所以走专门的物理删除接口。
   *
   * 删除失败时不清前端：清了之后用户以为已经删掉，实际数据还在，
   * 而且下次进页面也发现不了。保留现场并提示，用户可再点一次。
   */
  const resetPreview = async () => {
    const conversationId = previewConversationId ?? readPreviewConversationId(agentId);
    if (conversationId) {
      try {
        await purgePreviewConversation(conversationId);
      } catch {
        // 拦截器已经弹过错误提示，这里只保住本地状态
        return;
      }
    }
    // 清掉本地记住的 id，否则下次进页面又会按它去拉历史
    writePreviewConversationId(agentId, undefined);
    setPreviewConversationId(undefined);
    setPreviewMessages([]);
    setPreviewError(null);
  };
  const sendPreview = async () => {
    const content = previewText.trim();
    if (!content || previewRunning) return;
    let values: AgentInput & AgentDraft;
    try {
      values = await form.validateFields();
      // 预览需要先把当前表单同步为可运行草稿，但这不是用户主动点击保存，
      // 因此静默保存，避免聊天发送弹出「当前基础配置未发生变化」提示。
      await save(values, false);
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
      <Space className="agent-edit-shell" direction="vertical" size={22} style={{ width: '100%' }}>
        <div className="agent-edit-toolbar">
          <div className="agent-edit-toolbar-main">
            <Button className="agent-edit-back" icon={<ArrowLeftOutlined className="agent-back-icon" />} onClick={() => requestLeave('/app/agents')} aria-label="返回 Agent 列表" />
            <span className="agent-edit-toolbar-divider" aria-hidden="true" />
            <span className="agent-edit-identity-icon agent-bot-container" aria-hidden="true">
              <RobotOutlined className="agent-bot-icon" />
            </span>
            <div className="agent-edit-heading">
              <div className="agent-edit-heading-primary">
                <Tooltip title={formAgentName ?? agent?.name ?? '配置 Agent'}>
                  <Typography.Text className="agent-edit-agent-name" ellipsis>
                    {formAgentName ?? agent?.name ?? '配置 Agent'}
                  </Typography.Text>
                </Tooltip>
                {agent?.status === 'PUBLISHED' ? <Tag color="green">已发布</Tag> : <Tag className="agent-edit-draft-tag">草稿</Tag>}
              </div>
              <span className="agent-edit-heading-subtitle">Agent 配置工作台</span>
            </div>
          </div>
          <div className="agent-edit-toolbar-actions">
            {agent?.status === 'PUBLISHED' && agent.publishedVersionId && (
              <Button
                className="agent-eval-entry"
                icon={<ExperimentOutlined />}
                onClick={() => window.open(`/app/eval/experiments/new?agentId=${encodeURIComponent(agent.id)}&publishedVersionId=${encodeURIComponent(agent.publishedVersionId as string)}`, '_blank', 'noopener,noreferrer')}
              >
                发起评测
              </Button>
            )}
            <Select
              className="agent-build-mode-select"
              value="single"
              open={modeSelectOpen}
              onDropdownVisibleChange={setModeSelectOpen}
              suffixIcon={<DownOutlined className={`agent-mode-arrow${modeSelectOpen ? ' is-open' : ''}`} />}
              aria-label="构建模式"
              options={[
                { value: 'single', label: <span className="agent-build-mode-option"><span className="agent-bot-container"><RobotOutlined className="agent-bot-icon" /></span>单 Agent</span> },
                { value: 'multi', label: '多 Agent · 即将推出', disabled: true }
              ]}
            />
            <Button className="agent-preview-toggle" onClick={() => setPreviewOpen((current) => !current)}>
              {previewOpen ? <EyeInvisibleOutlined /> : <EyeOutlined />}
              {previewOpen ? '隐藏预览' : '显示预览'}
            </Button>
          </div>
        </div>
        <Form
          className="agent-edit-form"
          form={form}
          layout="vertical"
          onFinish={save}
          onValuesChange={() => setHasUnsavedChanges(true)}
        >
          <Row
            ref={workspaceRef}
            className={`agent-edit-workspace${previewOpen ? '' : ' agent-edit-workspace-full'}`}
            gutter={0}
            style={previewOpen ? { gridTemplateColumns: `minmax(420px, ${workspaceRatio}fr) 8px minmax(380px, ${100 - workspaceRatio}fr)` } : undefined}
          >
            <Col className="agent-config-column" xs={24} lg={15}>
              <Card className="agent-basic-card" title={<div className="model-config-heading"><span className="model-config-icon"><SettingOutlined /></span><span><strong>基础设置</strong></span></div>}>
                <section className="basic-settings-group">
                  <div className="basic-settings-group-heading"><span className="model-config-bar" /><span><strong>基本信息</strong></span></div>
                  <Form.Item name="name" label="名称" rules={[{ required: true }]}>
                    <Input maxLength={100} />
                  </Form.Item>
                  <Form.Item name="description" label="描述">
                    <Input.TextArea rows={3} />
                  </Form.Item>
                </section>
                <section className="basic-settings-group basic-settings-dialogue">
                  <div className="basic-settings-group-heading"><span className="model-config-bar" /><span><strong>对话设定</strong></span></div>
                  <Form.Item name="systemPrompt" label={<div className="agent-long-text-label"><span>System Prompt</span>
                    <Tooltip title="展开编辑">
                      <Button type="text" className="agent-long-text-expand" icon={<ExpandOutlined />} aria-label="展开编辑 System Prompt" onClick={() => openExpandedText('systemPrompt')}>展开编辑</Button>
                    </Tooltip>
                  </div>}>
                    <Input.TextArea className="agent-long-text-field agent-long-text-field--prompt" rows={7} placeholder="定义 Agent 的角色、语气和行为边界" />
                  </Form.Item>
                  <Form.Item name="welcomeMessage" label={<div className="agent-long-text-label"><span>欢迎语</span>
                    <Tooltip title="展开编辑">
                      <Button type="text" className="agent-long-text-expand" icon={<ExpandOutlined />} aria-label="展开编辑欢迎语" onClick={() => openExpandedText('welcomeMessage')}>展开编辑</Button>
                    </Tooltip>
                  </div>}>
                    <Input.TextArea className="agent-long-text-field agent-long-text-field--welcome" rows={6} />
                  </Form.Item>
                </section>
              </Card>
              <Card className="agent-model-card" title={<div className="model-config-heading"><span className="model-config-icon"><RobotOutlined /></span><span><strong>模型配置</strong></span><span className="model-config-badge">LLM Settings</span></div>}>
                <section className="model-config-section">
                  <h3><span className="model-config-bar" />基础模型</h3>
                  <div className="model-select-shell">
                    <span className="model-select-icon"><HddOutlined /></span>
                    <Form.Item name="modelConfigId" noStyle>
                      <Select
                        className="model-select"
                        allowClear={{ clearIcon: <CloseOutlined /> }}
                        placeholder="选择已启用的模型配置"
                        suffixIcon={null}
                        options={models.filter((model) => model.modelType === 'chat').map((model) => ({
                          value: model.id,
                          label: <span className="model-option"><strong>{model.name}</strong><small>{model.modelName}</small></span>
                        }))}
                      />
                    </Form.Item>
                  </div>
                </section>
                <div className="model-config-divider" />
                <section className="model-config-section model-sampling-section">
                  <h3><span className="model-config-bar" />采样参数</h3>
                  <div className="model-slider-field">
                    <div className="model-slider-label"><span>Temperature <Tooltip title="控制输出的随机性"><QuestionCircleOutlined /></Tooltip></span><Form.Item name="temperature" noStyle><InputNumber min={0} max={2} step={0.1} /></Form.Item></div>
                    <Form.Item name="temperature" noStyle><Slider min={0} max={2} step={0.1} tooltip={{ open: false }} /></Form.Item>
                    <div className="model-slider-hints"><span>稳定</span><span>多样</span></div>
                  </div>
                  <div className="model-slider-field">
                    <div className="model-slider-label"><span>Top P <Tooltip title="控制候选词的集中程度"><QuestionCircleOutlined /></Tooltip></span><Form.Item name="topP" noStyle><InputNumber min={0.01} max={1} step={0.05} /></Form.Item></div>
                    <Form.Item name="topP" noStyle><Slider min={0.01} max={1} step={0.05} tooltip={{ open: false }} /></Form.Item>
                    <div className="model-slider-hints"><span>更集中</span><span>更多样</span></div>
                  </div>
                </section>
                <div className="model-config-divider" />
                <section className="model-config-section">
                  <h3><span className="model-config-bar" />输出与上下文</h3>
                  <Row gutter={[16, 16]} className="model-output-grid">
                    <Col span={12}><Form.Item name="maxTokens" label={<span>最大 Token <Tooltip title="单次回复允许输出的最大 Token 数，必须为正整数。"><QuestionCircleOutlined /></Tooltip></span>}><InputNumber min={1} style={{ width: '100%' }} /></Form.Item></Col>
                    <Col span={12}><Form.Item name="historyTurns" label={<span>历史轮数 <Tooltip title="运行时保留的历史对话轮数；未单独配置时使用项目默认值 10。"><QuestionCircleOutlined /></Tooltip></span>}><InputNumber min={0} style={{ width: '100%' }} /></Form.Item></Col>
                    <Col span={12}>
                      <Form.Item
                        name="toolCallLimit"
                        label={<span>工具调用轮数上限 <Tooltip title="单次 Agent 运行允许的工具调用轮数上限，有效范围为 1～10；留空时使用默认值 3。"><QuestionCircleOutlined /></Tooltip></span>}
                      >
                        <InputNumber min={1} max={10} style={{ width: '100%' }} />
                      </Form.Item>
                    </Col>
                  </Row>
                </section>
                <div className="model-config-divider" />
                <section className="model-config-section">
                  <h3><span className="model-config-bar" />视觉理解</h3>
                  <Form.Item className="vision-model-field" label={<span className="vision-model-label"><EyeOutlined />视觉模型 <Tooltip title="配置 Agent 的图片理解模型。未选择时不启用图片理解能力。"><QuestionCircleOutlined /></Tooltip></span>}>
                    <Form.Item name="visionConfigId" noStyle>
                      <Select
                        className="vision-model-select"
                        allowClear={{ clearIcon: <CloseOutlined /> }}
                        placeholder="不选则不支持读图"
                        optionLabelProp="title"
                        options={models.filter((model) => model.modelType === 'vision').map((model) => ({
                          value: model.id,
                          title: `${model.name} · ${model.modelName}`,
                          label: <span className="model-option"><strong>{model.name}</strong><small>{model.modelName}</small></span>
                        }))}
                      />
                    </Form.Item>
                  </Form.Item>
                </section>
              </Card>
              <section className="resource-panel">
                <div className="resource-panel-heading">
                  <span className="model-config-icon"><AppstoreOutlined /></span>
                  <span><strong>能力与资源</strong></span>
                  <span className="resource-total">共 {resourceNames['knowledge-bases'].length + resourceNames.plugins.length + resourceNames.workflows.length} 项绑定</span>
                </div>
                <div className="resource-categories">
                  <section className="resource-category">
                    <div className="resource-category-heading">
                      <span className="resource-category-name"><span className="agent-resource-icon"><DatabaseOutlined /></span><strong>知识库</strong><span className="resource-count">{resourceNames['knowledge-bases'].length}</span></span>
                      <Button type="link" onClick={() => setBindingOpen(true)}>管理绑定</Button>
                    </div>
                    {renderResourceNames(resourceNames['knowledge-bases'])}
                  </section>
                  <section className="resource-category">
                    <div className="resource-category-heading">
                      <span className="resource-category-name"><span className="agent-resource-icon"><AppstoreOutlined /></span><strong>插件</strong><span className="resource-count">{resourceNames.plugins.length}</span></span>
                      <Button type="link" onClick={() => void openResources('plugins')}>管理绑定</Button>
                    </div>
                    {renderResourceNames(resourceNames.plugins)}
                  </section>
                  <section className="resource-category">
                    <div className="resource-category-heading">
                      <span className="resource-category-name"><span className="agent-resource-icon"><PartitionOutlined /></span><strong>工作流</strong><span className="resource-count">{resourceNames.workflows.length}</span></span>
                      <Button type="link" onClick={() => void openResources('workflows')}>管理绑定</Button>
                    </div>
                    {renderResourceNames(resourceNames.workflows)}
                  </section>
                </div>
              </section>
            </Col>
            {previewOpen && (
              <button
                type="button"
                className={`agent-workspace-resizer${workspaceResizing ? ' is-dragging' : ''}`}
                role="separator"
                aria-label="调整配置区与预览区宽度"
                aria-orientation="vertical"
                aria-valuemin={45}
                aria-valuemax={70}
                aria-valuenow={Math.round(workspaceRatio)}
                tabIndex={0}
                onPointerDown={startWorkspaceResize}
                onDoubleClick={resetWorkspaceRatio}
                onKeyDown={(event) => {
                  if (event.key === 'ArrowLeft') { event.preventDefault(); adjustWorkspaceRatio(-2); }
                  if (event.key === 'ArrowRight') { event.preventDefault(); adjustWorkspaceRatio(2); }
                  if (event.key === 'Home') { event.preventDefault(); setWorkspaceRatio(45); window.localStorage.setItem('lingda-agent-workspace-ratio', '45'); }
                  if (event.key === 'End') { event.preventDefault(); setWorkspaceRatio(70); window.localStorage.setItem('lingda-agent-workspace-ratio', '70'); }
                }}
              ><span aria-hidden="true" /></button>
            )}
            {previewOpen && (
              <Col className="agent-preview-column" xs={24} lg={9}>
                <AgentPreviewPanel
                  agentName={agent?.name}
                  systemPrompt={systemPrompt}
                  welcomeMessage={welcomeMessage}
                  messages={previewMessages}
                  input={previewText}
                  running={previewRunning}
                  restoring={previewRestoring}
                  error={previewError}
                  saved={previewReady}
                  onInputChange={setPreviewText}
                  onSend={() => void sendPreview()}
                  onReset={() => void resetPreview()}
                  onClose={() => setPreviewOpen(false)}
                  composerHeight={composerHeight}
                  onComposerResizeStart={startComposerResize}
                />
              </Col>
            )}
          </Row>
          <div className="agent-edit-actions">
            <Button onClick={() => requestLeave('/app/agents')}>取消</Button>
            <Space>
              {isDirty ? (
                <Tag color="gold">未保存修改</Tag>
              ) : (
                publicationStateLoaded && agent?.publishedVersionId && agent.hasUnpublishedChanges && (
                  <Tag color="orange">待发布修改</Tag>
                ) || (publicationStateLoaded && <Tag color="green">已保存</Tag>)
              )}
              <Button type="primary" htmlType="submit" loading={saving}>
                保存配置
              </Button>
              <Button
                onClick={() => void publish()}
                loading={publishing}
                disabled={!agent}
              >
                {agent?.status === 'PUBLISHED' ? '发布更新' : '发布 Agent'}
              </Button>
            </Space>
          </div>
        </Form>

        {/* 知识库绑定抽屉：后端 PUT /agents/{id}/knowledge-bases 是全量覆盖语义 */}
        <KnowledgeBindingDrawer
          agentId={agentId}
          open={bindingOpen}
          onClose={() => setBindingOpen(false)}
          onSaved={(_, revision) => {
            if (revision) setAgent((current) => current ? {
              ...current,
              revision,
              hasUnpublishedChanges: true
            } : current);
            void loadResourceNames().catch(() => message.error('资源名称刷新失败，请刷新后重试'));
          }}
        />
      </Space>
      <Modal
        className="agent-long-text-modal"
        title={<div className="agent-long-text-editor__header"><span className="agent-long-text-editor__icon"><EditOutlined /></span><div><strong>编辑 {expandedTextLabel}</strong><span>{expandedTextField === 'systemPrompt' ? '定义 Agent 的身份、行为和规则' : '设置 Agent 首次对话时的欢迎内容'}</span></div></div>}
        open={expandedTextField !== null}
        onCancel={() => closeExpandedText()}
        maskClosable
        closable
        footer={(
          <div className="agent-long-text-editor__footer">
            <span>应用后，修改将同步至配置表单。最终请点击页面底部的保存配置。</span>
            <Space>
              <Button onClick={() => closeExpandedText(true)}>取消</Button>
              <Button type="primary" onClick={applyExpandedText}>应用到配置</Button>
            </Space>
          </div>
        )}
        centered
        width={1000}
        destroyOnClose={false}
        styles={{ body: { padding: 0 }, header: { margin: 0, padding: 0, borderBottom: 0 }, footer: { margin: 0, padding: '16px 24px 20px', borderTop: 0 } }}
      >
        {expandedTextField && (
          <div className="agent-long-text-editor">
            <Input.TextArea
              className="agent-long-text-editor__input"
              autoFocus
              autoSize={{ minRows: 8, maxRows: 18 }}
              value={expandedTextValue}
              onChange={(event) => setExpandedTextDrafts((current) => ({ ...current, [expandedTextField]: event.target.value }))}
              aria-label={`编辑${expandedTextLabel}`}
            />
          </div>
        )}
      </Modal>
      <Modal
        className={resourceType ? 'plugin-binding-modal' : undefined}
        title={resourceType ? (
          <div className="plugin-binding-modal-title">
            <span className="plugin-binding-modal-icon">{resourceType === 'plugins' ? <ApiOutlined /> : <PartitionOutlined />}</span>
            <span><strong>{resourceType === 'plugins' ? '插件绑定' : '工作流绑定'}</strong><small>{resourceBindingsLoading ? '正在加载绑定…' : `已绑定 ${initialResources.length} 个${resourceLabel}`}</small></span>
          </div>
        ) : '绑定工作流'}
        open={Boolean(resourceType)}
        onCancel={closeResources}
        onOk={undefined}
        okText="保存绑定"
        cancelText="取消"
        width={resourceType ? 760 : undefined}
        centered
        styles={resourceType ? { body: { padding: 0 } } : undefined}
        footer={resourceType ? (
          <div className="plugin-binding-modal-footer">
            {resourceDirty && <Typography.Text type="secondary">有未保存的修改</Typography.Text>}
            <Space>
              <Button onClick={closeResources}>取消</Button>
              <Button type="primary" loading={resourceSaving} disabled={!resourceDirty} onClick={() => void saveResources()}>保存绑定</Button>
            </Space>
          </div>
        ) : undefined}
      >
        {resourceType ? (
          <div className="plugin-binding-modal-content">
            <section className="plugin-binding-section">
              <div className="plugin-binding-section-title"><strong>添加{resourceLabel}</strong></div>
              {resourceLoading ? (
                <div className="plugin-binding-state">正在加载{resourceLabel}…</div>
              ) : resourceLoadError ? (
                <div className="plugin-binding-state plugin-binding-state-error">
                  <span>{resourceLabel}列表加载失败</span>
                  <Button type="link" icon={<ReloadOutlined />} disabled={resourceLoading || resourceSaving} onClick={() => void (resourceInitialLoadFailed ? openResources(resourceType) : refreshResources())}>重试</Button>
                </div>
              ) : resourceOptions.length === 0 ? (
                <div className="plugin-binding-state">
                  <span>暂无可用{resourceLabel}</span>
                  <div className="plugin-binding-state-actions">
                    <Button type="link" icon={<PlusOutlined />} disabled={resourceSaving} onClick={openResourceManagement}>新建{resourceLabel}</Button>
                    <Button type="link" icon={<ReloadOutlined />} disabled={resourceLoading || resourceSaving} onClick={() => void refreshResources()}>刷新</Button>
                  </div>
                </div>
              ) : allResourcesBound ? (
                <div className="plugin-binding-state">
                  <span>所有可用{resourceLabel}均已绑定</span>
                  <div className="plugin-binding-state-actions">
                    <Button type="link" icon={<PlusOutlined />} disabled={resourceSaving} onClick={openResourceManagement}>新建{resourceLabel}</Button>
                    <Button type="link" icon={<ReloadOutlined />} disabled={resourceLoading || resourceSaving} onClick={() => void refreshResources()}>刷新</Button>
                  </div>
                </div>
              ) : (
                <div className="plugin-binding-select-row">
                  <Select
                    className="plugin-binding-select"
                    mode="multiple"
                    showSearch
                    value={selectedResources}
                    onChange={updateSelectedResources}
                    disabled={resourceSaving}
                    options={availableResourceOptions.map((item) => ({
                      value: resourceId(item),
                      label: `${item.name} · ${item.code}`,
                      title: `${item.name} · ${item.code}`
                    }))}
                    placeholder={`搜索并选择${resourceLabel}`}
                    optionFilterProp="label"
                    maxTagCount={0}
                    maxTagPlaceholder={() => `${selectedResourceCount} 个已选择`}
                  />
                  <Button type="text" icon={<PlusOutlined />} disabled={resourceSaving} onClick={openResourceManagement}>新建{resourceLabel}</Button>
                  <Button type="text" icon={<ReloadOutlined />} loading={resourceLoading} disabled={resourceSaving} onClick={() => void refreshResources()} aria-label={`刷新${resourceLabel}`} />
                </div>
              )}
            </section>
            <section className="plugin-binding-section plugin-binding-selected-section">
              <div className="plugin-binding-list-heading"><strong>已选择{resourceLabel}</strong><span>{selectedResourceCount} 个</span></div>
              {resourceBindingsLoading ? (
                <div className="plugin-binding-empty">正在加载已绑定{resourceLabel}…</div>
              ) : selectedResources.length > 0 ? (
                <div className="plugin-binding-list">
                  {selectedResources.map((selectedId) => {
                    return (
                      <div className="plugin-binding-item" key={selectedId}>
                        <span className="plugin-binding-item-icon">{resourceType === 'plugins' ? <ApiOutlined /> : <PartitionOutlined />}</span>
                        <span className="plugin-binding-item-main">
                          <Tooltip title={selectedResourceName(selectedId)}>
                            <Typography.Text className="plugin-binding-item-name" ellipsis>{selectedResourceName(selectedId)}</Typography.Text>
                          </Tooltip>
                          <span className="plugin-binding-item-code">{selectedResourceCode(selectedId)}</span>
                        </span>
                        <Tooltip title={resourceBindingSettings[selectedId]?.enabled === false ? '已停用' : '已启用'}>
                          <Switch
                            size="small"
                            disabled={resourceSaving}
                            checked={resourceBindingSettings[selectedId]?.enabled !== false}
                            aria-label={`${selectedResourceName(selectedId)}${resourceBindingSettings[selectedId]?.enabled === false ? '已停用' : '已启用'}`}
                            onChange={(enabled) => updateResourceEnabled(selectedId, enabled)}
                          />
                        </Tooltip>
                        {initialResources.includes(selectedId) ? null : <Tag className="plugin-binding-status">待保存</Tag>}
                        <Button type="text" className="plugin-binding-remove" icon={<DeleteOutlined />} disabled={resourceSaving} onClick={() => setSelectedResources((current) => current.filter((id) => id !== selectedId))}>移除</Button>
                      </div>
                    );
                  })}
                </div>
              ) : <div className="plugin-binding-empty">{resourceType === 'plugins' ? <ApiOutlined /> : <PartitionOutlined />}<span>暂未选择{resourceLabel}</span></div>}
            </section>
          </div>
        ) : null}
      </Modal>
    </Layout.Content>
  );
}
