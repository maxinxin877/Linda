import { useCallback, useEffect, useRef, useState, type CSSProperties } from 'react';
import {
  ApiOutlined,
  AppstoreOutlined,
  ArrowLeftOutlined,
  CheckOutlined,
  DatabaseOutlined,
  DeleteOutlined,
  EditOutlined,
  FlagOutlined,
  HistoryOutlined,
  NodeIndexOutlined,
  PlayCircleOutlined,
  PlusOutlined,
  RobotOutlined,
  SearchOutlined,
  SaveOutlined,
  SendOutlined,
  SyncOutlined
} from '@ant-design/icons';
import { useNavigate, useSearchParams } from 'react-router-dom';
import { Button, Input, Modal, theme } from 'antd';
import {
  ReactFlow,
  Background,
  BackgroundVariant,
  Controls,
  MiniMap,
  addEdge,
  useNodesState,
  useEdgesState,
  type Edge,
  type Connection,
  type NodeTypes
} from '@xyflow/react';
import { serializeWorkflowDefinition } from '../../utils/workflowSerializer';
import { message } from '../../utils/message';
import {
  cancelWorkflowRun,
  getWorkflowRunDetail,
  listWorkflowVersions,
  publishWorkflow,
  type WorkflowVersionItem,
  type WorkflowVersionList,
  WorkflowApiError
} from '../../api/workflow';
import ErrorToast from '../status/ErrorToast';
import NodeConfigPanel from './NodeConfigPanel';
import RunParametersDialog from './RunParametersDialog';
import RunResultPanel from './RunResultPanel';
import {
  WorkflowPublishModal,
  WorkflowVersionsDrawer
} from './WorkflowPublishModal';
import WorkflowNode, {
  WorkflowNodeActionsContext,
  type WorkflowNodeRunState,
} from './WorkflowNode';
import type {
  LoopNodeData,
  RunWorkflowPayload,
  WorkflowEdge,
  WorkflowNode as WorkflowNodeType,
  WorkflowNodeData,
  WorkflowNodeType as WorkflowNodeKind,
  WorkflowInputField,
  WorkflowRecord,
  WorkflowRunResponse,
  WorkflowRunResultState,
  WorkflowUpdatePayload
} from '../../types/workflow';
import {
  getRunOutcome,
  normalizeWorkflowNodeStatus,
  summarizeWorkflowRunResult,
} from '../../utils/workflowRunResult';
import '@xyflow/react/dist/style.css';
import '../../styles/workflow/editor.css';

const nodeTitles: Record<WorkflowNodeKind, string> = {
  start: '开始',
  llm: '大模型',
  knowledge: '知识库',
  plugin: '插件',
  condition: '条件判断',
  http: 'HTTP 请求',
  assign: '变量赋值',
  loop: '循环节点',
  end: '结束'
};

const nodeTypes: NodeTypes = {
  start: WorkflowNode,
  llm: WorkflowNode,
  knowledge: WorkflowNode,
  plugin: WorkflowNode,
  condition: WorkflowNode,
  http: WorkflowNode,
  assign: WorkflowNode,
  loop: WorkflowNode,
  end: WorkflowNode,
  default: WorkflowNode
};

/** 各节点类型的默认 data：新建节点与新建循环体共用同一份初始化逻辑 */
function createDefaultNodeData(type: WorkflowNodeKind): WorkflowNodeData {
  switch (type) {
    case 'start':
      return { inputs: [] };
    case 'llm':
      return {
        model: '',
        systemPrompt: '',
        userPrompt: '',
        outputs: [{ name: 'output', type: 'string' }]
      };
    case 'knowledge':
      return {
        kbId: undefined,
        query: '',
        topK: 5,
        minScore: 0.5,
        inputs: [],
        outputs: [{ name: 'output', type: 'string' }]
      };
    case 'plugin':
      return {
        toolName: '',
        inputs: [],
        outputs: [{ name: 'output', type: 'object' }]
      };
    case 'condition':
      return { left: '', op: 'notEmpty', right: '' };
    case 'http':
      return {
        label: 'HTTP 请求',
        url: '',
        method: 'GET',
        headers: [],
        body: '',
        timeoutMs: 20000,
        allowNon2xx: false
      };
    case 'assign':
      return { label: '变量赋值', assignments: [] };
    case 'loop':
      return {
        label: '循环节点',
        mode: 'array',
        items: '',
        count: 3,
        itemVar: 'item',
        maxIterations: 20,
        onItemError: 'fail'
      };
    case 'end':
      return { outputs: [{ name: 'result', value: '' }] };
  }
  return {} as WorkflowNodeData;
}

/** 所有被 Loop 绑定的循环体节点 id：展示时隐藏，保存时剔除它们的主流程边 */
function collectLoopBodyIds(nodes: WorkflowNodeType[]): Set<string> {
  const ids = new Set<string>();
  nodes.forEach((node) => {
    if (node.type === 'loop') {
      const bodyId = (node.data as LoopNodeData).bodyNode;
      if (bodyId) ids.add(bodyId);
    }
  });
  return ids;
}

type NodeLibraryCategory = 'all' | 'basic' | 'ai' | 'logic' | 'tool' | 'data';

const NODE_LIBRARY_CATEGORIES: Array<{ key: NodeLibraryCategory; label: string }> = [
  { key: 'all', label: '全部' },
  { key: 'basic', label: '基础' },
  { key: 'ai', label: 'AI' },
  { key: 'logic', label: '逻辑' },
  { key: 'tool', label: '工具' },
  { key: 'data', label: '数据' }
];

const NODE_LIBRARY_ITEMS: Array<{
  type: WorkflowNodeKind;
  name: string;
  description: string;
  category: Exclude<NodeLibraryCategory, 'all'>;
  enabled: boolean;
  icon: 'start' | 'llm' | 'knowledge' | 'condition' | 'http' | 'plugin' | 'assign' | 'loop' | 'end';
}> = [
  { type: 'start', name: '开始', description: '定义工作流输入参数', category: 'basic', enabled: true, icon: 'start' },
  { type: 'end', name: '结束', description: '组装并输出最终结果', category: 'basic', enabled: true, icon: 'end' },
  { type: 'llm', name: '大模型', description: '调用已配置的大模型生成回答', category: 'ai', enabled: true, icon: 'llm' },
  { type: 'knowledge', name: '知识库检索', description: '从已绑定知识库检索相关内容', category: 'ai', enabled: true, icon: 'knowledge' },
  { type: 'condition', name: '条件判断', description: '按比较结果进入“是”或“否”分支', category: 'logic', enabled: true, icon: 'condition' },
  { type: 'http', name: 'HTTP 请求', description: '调用外部 HTTP 接口（仅支持 https）', category: 'tool', enabled: true, icon: 'http' },
  { type: 'plugin', name: '插件调用', description: '调用已安装插件中的工具', category: 'tool', enabled: true, icon: 'plugin' },
  { type: 'assign', name: '变量赋值', description: '写入工作流变量，供下游节点引用', category: 'data', enabled: true, icon: 'assign' },
  { type: 'loop', name: '循环', description: '按数组逐项执行循环体节点（Loop）', category: 'logic', enabled: true, icon: 'loop' }
];

function nodeLibraryIcon(icon: (typeof NODE_LIBRARY_ITEMS)[number]['icon']) {
  if (icon === 'start') return <PlayCircleOutlined />;
  if (icon === 'llm') return <RobotOutlined />;
  if (icon === 'knowledge') return <DatabaseOutlined />;
  if (icon === 'condition') return <NodeIndexOutlined />;
  if (icon === 'http') return <ApiOutlined />;
  if (icon === 'plugin') return <AppstoreOutlined />;
  if (icon === 'assign') return <EditOutlined />;
  if (icon === 'loop') return <SyncOutlined />;
  return <FlagOutlined />;
}

type WorkflowEditorProps = {
  workflow: WorkflowRecord;
  onBack: () => void;
  onSave: (payload: WorkflowUpdatePayload) => Promise<WorkflowRecord>;
  onRun: (
    payload: RunWorkflowPayload,
    onSnapshot?: (snapshot: WorkflowRunResponse) => void,
    signal?: AbortSignal
  ) => Promise<WorkflowRunResponse>;
  onDelete: () => Promise<void>;
};

/**
 * 新建画布预置的开始/结束节点带 data.pinned：可拖动，但不可删除。
 * 它们是链路唯一的输入起点与输出终点，删掉画布就没有骨架了。
 */
function isPinnedNode(node: WorkflowNodeType): boolean {
  return 'pinned' in node.data && node.data.pinned === true;
}

function createSnapshot(
  name: string,
  description: string,
  status: string,
  definition: ReturnType<typeof serializeWorkflowDefinition>
) {
  return JSON.stringify({
    name,
    description,
    status,
    definition
  });
}

function WorkflowEditor({ workflow, onBack, onSave, onRun, onDelete }: WorkflowEditorProps) {
  const { token } = theme.useToken();
  const navigate = useNavigate();
  const [isEditingName, setIsEditingName] = useState(false);

  // 控制添加节点菜单显示
  const [showNodeMenu, setShowNodeMenu] = useState(false);
  const [nodeSearch, setNodeSearch] = useState('');
  const [nodeCategory, setNodeCategory] = useState<NodeLibraryCategory>('all');
  const [showMiniMap, setShowMiniMap] = useState(false);

  const [workflowName, setWorkflowName] = useState(workflow.name);
  const [nodes, setNodes, onNodesChange] = useNodesState<WorkflowNodeType>(
    workflow.definition.nodes
  );
  const [selectedNode, setSelectedNode] = useState<WorkflowNodeType | null>(null);
  const [edges, setEdges, onEdgesChange] = useEdgesState<WorkflowEdge>(workflow.definition.edges);
  // 描述上限 500：历史数据超长的部分在打开时即截断，保存不会写回超限内容
  const workflowDescription = (workflow.description ?? '').slice(0, 500);
  /*
   * 发布成功后后端会把工作流置为 active；这里同步本地状态，
   * 否则用户发布后再保存草稿会把 status 写回 draft，Agent 就看不到新版本了。
   * 注意不能用 workflow.status 直接派生：它只在组件重挂载时更新。
   */
  const [workflowStatus, setWorkflowStatus] = useState(workflow.status ?? 'draft');
  const [savedSnapshot, setSavedSnapshot] = useState(() =>
    createSnapshot(workflow.name, workflow.description, workflowStatus, workflow.definition)
  );
  const [isSaving, setIsSaving] = useState(false);
  const [isRunning, setIsRunning] = useState(false);
  const [isDeleting, setIsDeleting] = useState(false);
  const [actionMessage, setActionMessage] = useState('');
  const [actionError, setActionError] = useState('');
  const [runDialogInputs, setRunDialogInputs] = useState<WorkflowInputField[] | null>(null);
  const [runResult, setRunResult] = useState<WorkflowRunResultState | null>(null);
  const [runResultOpen, setRunResultOpen] = useState(false);
  const [cancelLoading, setCancelLoading] = useState(false);
  const [cancelRequested, setCancelRequested] = useState(false);
  const [publishOpen, setPublishOpen] = useState(false);
  const [publishLoading, setPublishLoading] = useState(false);
  const [publishError, setPublishError] = useState<string | null>(null);
  const [publishResult, setPublishResult] = useState<WorkflowVersionItem | null>(null);
  const [versionsOpen, setVersionsOpen] = useState(false);
  const [versionsLoading, setVersionsLoading] = useState(false);
  const [versionsError, setVersionsError] = useState<string | null>(null);
  const [versionsData, setVersionsData] = useState<WorkflowVersionList | null>(null);
  const [exitDialogOpen, setExitDialogOpen] = useState(false);
  const [searchParams] = useSearchParams();
  /* 运行记录列表点进来时带 ?runId=xxx：详情直接开在画布上 */
  const initialRunId = searchParams.get('runId') ?? '';
  const [viewRunId, setViewRunId] = useState(initialRunId);
  const runAbortRef = useRef<AbortController | null>(null);
  const runSequenceRef = useRef(0);
  const loopBodyIds = collectLoopBodyIds(nodes);
  /*
   * 循环体节点不能出现在主流程边里：即使历史数据残留了指向它的边，
   * 保存 / 快照对比也只带过滤后的 edges；状态里的原始 edges 不动。
   */
  const persistableEdges = edges.filter(
    (edge) => !loopBodyIds.has(edge.source) && !loopBodyIds.has(edge.target)
  );
  const currentDefinition = serializeWorkflowDefinition(nodes, persistableEdges);
  const currentSnapshot = createSnapshot(
    workflowName,
    workflowDescription,
    workflowStatus,
    currentDefinition
  );
  const isDirty = currentSnapshot !== savedSnapshot;
  const normalizedNodeSearch = nodeSearch.trim().toLowerCase();
  const visibleNodeLibraryItems = NODE_LIBRARY_ITEMS.filter((item) => {
    const inCategory =
      nodeCategory === 'all' || item.category === nodeCategory;
    const inSearch =
      !normalizedNodeSearch ||
      item.name.toLowerCase().includes(normalizedNodeSearch) ||
      item.description.toLowerCase().includes(normalizedNodeSearch);
    return inCategory && inSearch;
  });
  const runData =
    runResult && 'data' in runResult ? runResult.data : undefined;
  const runSummary =
    runData === undefined ? null : summarizeWorkflowRunResult(runData);
  const nodeRunStates: Record<string, WorkflowNodeRunState> = {};

  runSummary?.nodes.forEach((node) => {
    nodeRunStates[node.nodeId] = {
      status: normalizeWorkflowNodeStatus(node.status),
      durationMs: node.durationMs,
      errorMessage: node.error,
    };
  });
  if (runSummary?.failedNodeId) {
    nodeRunStates[runSummary.failedNodeId] = {
      ...nodeRunStates[runSummary.failedNodeId],
      status: 'failed'
    };
  }
  /*
   * 循环体节点仍保存在完整 nodes 里，只是不在主画布渲染：
   * 这里单独产出展示层数据，保存 / 运行 / 序列化仍然使用完整 nodes。
   */
  const nodesById = new Map(nodes.map((node) => [node.id, node]));
  // 面板始终读最新 nodes：创建/更换/移除循环体后 bodyNode 立刻反映到表单
  const panelNode = selectedNode
    ? nodes.find((node) => node.id === selectedNode.id) ?? selectedNode
    : null;

  const renderNodes = nodes
    .filter((node) => !loopBodyIds.has(node.id))
    .map((node) => {
      const base = {
        ...node,
        // 预置端点只允许拖动，不允许删除：deletable 是 React Flow 原生字段，
        // 置 false 后 Backspace/Delete 选中删除也会被拦下（拖拽不受影响）。
        ...(isPinnedNode(node) ? { deletable: false } : {}),
        data: {
          ...node.data,
          __workflowRuntime: nodeRunStates[node.id]
        }
      };

      if (node.type === 'loop') {
        const bodyId = (node.data as LoopNodeData).bodyNode;
        const body = bodyId ? nodesById.get(bodyId) : undefined;
        return {
          ...base,
          data: {
            ...base.data,
            __loopBodyId: bodyId ?? '',
            // 只用于渲染的只读快照，不参与保存
            __loopBody: body
              ? {
                  id: body.id,
                  type: body.type,
                  data: body.data,
                  runtime: nodeRunStates[body.id]
                }
              : null
          }
        } as unknown as WorkflowNodeType;
      }

      return base as WorkflowNodeType;
    });

  const renderEdges = edges
    .filter((edge) => !loopBodyIds.has(edge.source) && !loopBodyIds.has(edge.target))
    .map((edge) => {
    const targetNode = runSummary?.nodes.find(
      (node) =>
        node.nodeId === edge.target &&
        normalizeWorkflowNodeStatus(node.status) === 'running'
    );
    const active =
      targetNode !== undefined &&
      (targetNode.from.length === 0 || targetNode.from.includes(edge.source));

    return active
      ? {
          ...edge,
          animated: true,
          className: [edge.className, 'workflow-edge--running'].filter(Boolean).join(' ')
        }
      : edge;
    });

  const editorStyle = {
    '--workflow-primary': token.colorPrimary,
    '--workflow-primary-hover': token.colorPrimaryHover,
    '--workflow-primary-active': token.colorPrimaryActive,
    '--workflow-primary-bg': token.colorPrimaryBg,
    '--workflow-primary-border': token.colorPrimaryBorder,
    '--workflow-token-text': token.colorText,
    '--workflow-token-text-secondary': token.colorTextSecondary,
    '--workflow-token-surface': token.colorBgContainer,
    '--workflow-token-canvas': token.colorBgLayout,
    '--workflow-token-sunken': token.colorFillQuaternary,
    '--workflow-token-border': token.colorBorderSecondary,
    '--workflow-token-border-strong': token.colorBorder,
    '--workflow-success': token.colorSuccess,
    '--workflow-warning': token.colorWarning,
    '--workflow-error': token.colorError,
    '--workflow-radius': `${token.borderRadiusLG}px`,
  } as CSSProperties;

  useEffect(() => {
    if (!isDirty) return;

    const handleBeforeUnload = (event: BeforeUnloadEvent) => {
      event.preventDefault();
      event.returnValue = '';
    };

    window.addEventListener('beforeunload', handleBeforeUnload);
    return () => window.removeEventListener('beforeunload', handleBeforeUnload);
  }, [isDirty]);

  useEffect(
    () => () => {
      runSequenceRef.current += 1;
      runAbortRef.current?.abort();
    },
    []
  );

  // 更新节点数据
  const updateNodeData = (nodeId: string, field: string, value: unknown) => {
    setNodes(
      (currentNodes) =>
        currentNodes.map((node) =>
          node.id === nodeId
            ? {
                ...node,
                data: {
                  ...node.data,
                  [field]: value
                } as WorkflowNodeData
              }
            : node
        ) as WorkflowNodeType[]
    );

    setSelectedNode((currentNode) =>
      currentNode && currentNode.id === nodeId
        ? ({
            ...currentNode,
            data: {
              ...currentNode.data,
              [field]: value
            } as WorkflowNodeData
          } as WorkflowNodeType)
        : currentNode
    );
  };
  /** 循环体节点不能参与主流程连线：连线入口统一用这个判断拦 */
  const isLoopBodyNodeId = useCallback(
    (nodeId: string) =>
      nodes.some(
        (node) =>
          node.type === 'loop' && (node.data as LoopNodeData).bodyNode === nodeId
      ),
    [nodes]
  );

  const onConnect = useCallback(
    (connection: Connection) => {
      if (
        (connection.source && isLoopBodyNodeId(connection.source)) ||
        (connection.target && isLoopBodyNodeId(connection.target))
      ) {
        message.warning('循环体节点不能连接主流程连线。');
        return;
      }
      setEdges((currentEdges) => addEdge(connection, currentEdges));
    },
    [isLoopBodyNodeId, setEdges]
  );

  const isValidConnection = useCallback(
    (connection: Edge | Connection) =>
      !(connection.source && isLoopBodyNodeId(connection.source)) &&
      !(connection.target && isLoopBodyNodeId(connection.target)),
    [isLoopBodyNodeId]
  );

  const deleteNode = useCallback(
    (nodeId: string) => {
      // 兜底：即使按钮/快捷键漏网，也不允许删掉预置的开始/结束节点
      if (nodes.some((node) => node.id === nodeId && isPinnedNode(node))) {
        return;
      }

      const target = nodes.find((node) => node.id === nodeId);
      const bodyId =
        target?.type === 'loop' ? (target.data as LoopNodeData).bodyNode : undefined;
      const removed = new Set<string>([nodeId, ...(bodyId ? [bodyId] : [])]);

      setNodes((currentNodes) =>
        currentNodes
          .filter((node) => !removed.has(node.id))
          .map((node) =>
            node.type === 'loop' &&
            removed.has((node.data as LoopNodeData).bodyNode ?? '')
              ? { ...node, data: { ...node.data, bodyNode: undefined } }
              : node
          ) as WorkflowNodeType[]
      );
      setEdges((currentEdges) =>
        currentEdges.filter(
          (edge) => !removed.has(edge.source) && !removed.has(edge.target)
        )
      );
      setSelectedNode((currentNode) =>
        currentNode && removed.has(currentNode.id) ? null : currentNode
      );
    },
    [nodes, setEdges, setNodes]
  );

  const selectNodeById = useCallback(
    (nodeId: string) => {
      const target = nodes.find((node) => node.id === nodeId);
      if (target) setSelectedNode(target);
    },
    [nodes]
  );

  /** 创建或替换循环体：始终生成新普通节点，旧循环体节点删除，避免孤立节点 */
  const upsertLoopBody = useCallback(
    (loopId: string, type: WorkflowNodeKind) => {
      const loop = nodes.find((node) => node.id === loopId);
      if (!loop || loop.type !== 'loop') return;

      const oldBodyId = (loop.data as LoopNodeData).bodyNode;
      const bodyId = `node-${Date.now()}`;
      const bodyNode = {
        id: bodyId,
        type,
        position: { x: loop.position.x + 24, y: loop.position.y + 150 },
        data: createDefaultNodeData(type)
      } as WorkflowNodeType;

      setNodes((currentNodes) => [
        ...currentNodes
          .filter((node) => node.id !== oldBodyId && node.id !== bodyId)
          .map((node) =>
            node.id === loopId
              ? { ...node, data: { ...node.data, bodyNode: bodyId } }
              : node
          ),
        bodyNode
      ] as WorkflowNodeType[]);
      setEdges((currentEdges) =>
        currentEdges.filter(
          (edge) =>
            edge.source !== oldBodyId &&
            edge.target !== oldBodyId &&
            edge.source !== bodyId &&
            edge.target !== bodyId
        )
      );
      setSelectedNode(bodyNode);
    },
    [nodes, setEdges, setNodes]
  );

  const removeLoopBody = useCallback(
    (loopId: string) => {
      const loop = nodes.find((node) => node.id === loopId);
      const bodyId =
        loop?.type === 'loop' ? (loop.data as LoopNodeData).bodyNode : undefined;
      if (!bodyId) return;

      setNodes((currentNodes) =>
        currentNodes
          .filter((node) => node.id !== bodyId)
          .map((node) =>
            node.id === loopId
              ? { ...node, data: { ...node.data, bodyNode: undefined } }
              : node
          ) as WorkflowNodeType[]
      );
      setEdges((currentEdges) =>
        currentEdges.filter(
          (edge) => edge.source !== bodyId && edge.target !== bodyId
        )
      );
      setSelectedNode((currentNode) =>
        currentNode?.id === bodyId ? null : currentNode
      );
    },
    [nodes, setEdges, setNodes]
  );

  /*
   * React Flow 的 Backspace/Delete 删除走 onNodesChange：删除 Loop 时把它的
   * 循环体节点一起带走，避免留下 bodyNode 指向不存在节点的孤立数据。
   */
  const handleNodesChange = useCallback(
    (changes: Parameters<typeof onNodesChange>[0]) => {
      const removedIds = changes
        .filter((change) => change.type === 'remove')
        .map((change) => change.id);

      if (removedIds.length === 0) {
        onNodesChange(changes);
        return;
      }

      const extraBodyIds = new Set<string>();
      removedIds.forEach((id) => {
        const node = nodes.find((item) => item.id === id);
        if (node?.type === 'loop') {
          const bodyId = (node.data as LoopNodeData).bodyNode;
          if (bodyId) extraBodyIds.add(bodyId);
        }
      });
      const allRemoved = new Set<string>([...removedIds, ...extraBodyIds]);

      onNodesChange(changes);
      if (extraBodyIds.size > 0) {
        onNodesChange(
          [...extraBodyIds].map((id) => ({
            id,
            type: 'remove' as const
          })) as Parameters<typeof onNodesChange>[0]
        );
      }
      setEdges((currentEdges) =>
        currentEdges.filter(
          (edge) => !allRemoved.has(edge.source) && !allRemoved.has(edge.target)
        )
      );
      setNodes((currentNodes) =>
        currentNodes.map((node) =>
          node.type === 'loop' &&
          allRemoved.has((node.data as LoopNodeData).bodyNode ?? '')
            ? { ...node, data: { ...node.data, bodyNode: undefined } }
            : node
        ) as WorkflowNodeType[]
      );
    },
    [nodes, onNodesChange, setEdges, setNodes]
  );

  const handleSave = async (): Promise<boolean> => {
    if (isSaving || isRunning || isDeleting) {
      return false;
    }

    const name = workflowName.trim();

    if (!name) {
      setActionError('工作流名称不能为空');
      return false;
    }

    const payload: WorkflowUpdatePayload = {
      name,
      description: workflowDescription,
      definition: currentDefinition,
      status: workflowStatus
    };
    const savedAtStart = createSnapshot(
      name,
      workflowDescription,
      workflowStatus,
      payload.definition
    );

    setWorkflowName(name);
    setIsSaving(true);
    setActionError('');
    setActionMessage('');

    try {
      await onSave(payload);
      setSavedSnapshot(savedAtStart);
      setActionMessage('保存成功');
      return true;
    } catch (error) {
      setActionError(error instanceof Error ? error.message : '保存工作流失败');
      return false;
    } finally {
      setIsSaving(false);
    }
  };

  const loadVersions = useCallback(async (): Promise<void> => {
    setVersionsLoading(true);
    setVersionsError(null);
    try {
      setVersionsData(await listWorkflowVersions(workflow.workflowId));
    } catch (error) {
      setVersionsError(
        error instanceof Error ? error.message : '版本记录加载失败'
      );
    } finally {
      setVersionsLoading(false);
    }
  }, [workflow.workflowId]);

  const openVersions = (): void => {
    setVersionsOpen(true);
    void loadVersions();
  };

  const openPublish = (): void => {
    setPublishResult(null);
    setPublishError(null);
    setPublishOpen(true);
  };

  /*
   * 发布前先把草稿存成后端库里的最新版本：发布接口 definition 传 null 表示
   * 「发布已保存的草稿」，所以保存失败必须中止，不能把旧内容发上线。
   */
  const handlePublish = async (note: string): Promise<void> => {
    if (publishLoading) return;

    setPublishLoading(true);
    setPublishError(null);
    try {
      if (isDirty) {
        const saved = await handleSave();
        if (!saved) {
          setPublishError('保存草稿失败，已中止发布');
          return;
        }
      }

      const version = await publishWorkflow(workflow.workflowId, {
        definition: null,
        note: note.trim() || undefined
      });
      setPublishResult(version);
      // 发布即上线：本地状态与后端保持一致，后续保存不会再写回 draft
      setWorkflowStatus('active');
      setSavedSnapshot(
        createSnapshot(workflowName, workflowDescription, 'active', currentDefinition)
      );
      message.success(`已发布 v${version.versionNo}`);
      if (versionsOpen) void loadVersions();
    } catch (error) {
      // DUPLICATE_SUBMIT 等后端错误原样展示，不自动重试
      setPublishError(error instanceof Error ? error.message : '发布失败');
    } finally {
      setPublishLoading(false);
    }
  };

  const handleRequestBack = () => {
    if (isSaving) return;

    if (isDirty) {
      setExitDialogOpen(true);
      return;
    }

    onBack();
  };

  const handleDiscardAndExit = () => {
    setExitDialogOpen(false);
    onBack();
  };

  const handleSaveAndExit = async () => {
    if (await handleSave()) {
      setExitDialogOpen(false);
      onBack();
    }
  };

  const handleOpenRunDialog = () => {
    if (isRunning || isSaving || isDeleting) {
      return;
    }

    if (isDirty) {
      setActionError('请先保存当前修改后再运行工作流');
      return;
    }

    const startNodes = nodes.filter((node) => node.type === 'start');

    if (startNodes.length === 0) {
      setActionError('未找到开始节点，无法运行工作流');
      return;
    }

    if (startNodes.length > 1) {
      setActionError('当前运行仅支持一个开始节点');
      return;
    }

    setActionError('');
    setActionMessage('');
    setRunResult(null);
    setRunResultOpen(false);
    setRunDialogInputs(startNodes[0].data.inputs);
  };

  const handleRunWorkflow = async (inputParams: Record<string, unknown>) => {
    if (isRunning || isSaving || isDeleting) {
      return;
    }

    setIsRunning(true);
    setCancelRequested(false);
    setCancelLoading(false);
    // 自己发起运行后停止回放列表点进来的旧运行，避免轮询把面板覆盖回旧结果
    setViewRunId('');
    setActionError('');
    setActionMessage('');
    setRunDialogInputs(null);
    setRunResult({ status: 'running' });
    setRunResultOpen(true);
    runAbortRef.current?.abort();
    const sequence = runSequenceRef.current + 1;
    runSequenceRef.current = sequence;
    const controller = new AbortController();
    runAbortRef.current = controller;

    try {
      const result = await onRun(
        {
          workflowId: workflow.workflowId,
          toolCallId: `call_${Date.now()}`,
          inputParams
        },
        (snapshot) => {
          if (runSequenceRef.current !== sequence) return;
          const snapshotSummary = summarizeWorkflowRunResult(snapshot.data);
          const outcome = getRunOutcome(snapshotSummary);
          if (outcome === 'failed') {
            const error = snapshotSummary.errorMessage || '工作流执行失败';
            setRunResult({
              status: 'error',
              error,
              data: snapshot.data,
              traceId: snapshot.traceId,
              detailError: snapshot.detailError
            });
          } else {
            setRunResult({
              status: outcome,
              data: snapshot.data,
              traceId: snapshot.traceId,
              detailError: snapshot.detailError
            });
          }
        },
        controller.signal
      );
      if (runSequenceRef.current !== sequence) return;
      const summary = summarizeWorkflowRunResult(result.data);
      const outcome = getRunOutcome(summary);

      if (outcome === 'failed') {
        const error = summary.errorMessage || '工作流执行失败';
        setRunResult({
          status: 'error',
          error,
          data: result.data,
          traceId: result.traceId,
          detailError: result.detailError
        });
        setActionError(error);
      } else if (outcome === 'success') {
        setRunResult({
          status: 'success',
          data: result.data,
          traceId: result.traceId,
          detailError: result.detailError
        });
        setActionMessage(
          result.detailError
            ? '工作流执行完成，运行详情暂不可用'
            : '工作流运行完成'
        );
      } else {
        setRunResult({
          status: 'running',
          data: result.data,
          traceId: result.traceId,
          detailError: result.detailError
        });
        if (result.detailError) {
          setActionMessage('运行详情暂不可用，暂时无法获取节点状态');
        }
      }
    } catch (error) {
      if (controller.signal.aborted || runSequenceRef.current !== sequence) return;
      const failureData =
        error instanceof WorkflowApiError ? error.data : undefined;
      const failureTraceId =
        error instanceof WorkflowApiError ? error.traceId : undefined;
      setRunResult({
        status: 'error',
        error: error instanceof Error ? error.message : '运行工作流失败',
        data: failureData,
        traceId: failureTraceId
      });
    } finally {
      if (runSequenceRef.current === sequence && runAbortRef.current === controller) {
        runAbortRef.current = null;
      }
      if (!controller.signal.aborted && runSequenceRef.current === sequence) {
        setIsRunning(false);
      }
    }
  };

  /*
   * 运行记录列表点进来时带 ?runId=xxx：详情直接开在画布上。
   * 跑着的运行继续按 1s 轮询，直到状态不再变化；中止后也靠它刷新到 failed。
   */
  useEffect(() => {
    if (!viewRunId) return;

    const controller = new AbortController();
    let active = true;
    let opened = false;
    let timer = 0;

    const applySnapshot = (snapshot: WorkflowRunResponse): string => {
      const summary = summarizeWorkflowRunResult(snapshot.data);
      const outcome = getRunOutcome(summary);
      if (outcome === 'failed') {
        setRunResult({
          status: 'error',
          error: summary.errorMessage || '工作流执行失败',
          data: snapshot.data,
          traceId: snapshot.traceId
        });
      } else if (outcome === 'success') {
        setRunResult({
          status: 'success',
          data: snapshot.data,
          traceId: snapshot.traceId
        });
      } else {
        setRunResult({
          status: 'running',
          data: snapshot.data,
          traceId: snapshot.traceId
        });
      }
      if (!opened) {
        opened = true;
        setRunResultOpen(true);
      }
      return summary.report.status?.toLowerCase() ?? '';
    };

    const poll = async (): Promise<void> => {
      while (active) {
        try {
          const snapshot = await getWorkflowRunDetail(viewRunId, controller.signal);
          if (!active) return;
          const status = applySnapshot(snapshot);
          if (status !== 'running' && status !== 'pending' && status !== 'cancelling') {
            return;
          }
        } catch {
          // 记录不存在或网络失败时保持画布可用，不打断编辑
          return;
        }
        await new Promise<void>((resolve) => {
          timer = window.setTimeout(resolve, 1000);
        });
      }
    };

    setCancelRequested(false);
    void poll();

    return () => {
      active = false;
      window.clearTimeout(timer);
      controller.abort();
    };
  }, [viewRunId]);

  const activeRunId =
    runResult && 'data' in runResult
      ? summarizeWorkflowRunResult(runResult.data).runId ?? ''
      : '';

  const handleCancelRun = async (): Promise<void> => {
    if (!activeRunId || cancelLoading || cancelRequested) return;

    setCancelLoading(true);
    setActionError('');
    try {
      const response = await cancelWorkflowRun(activeRunId);
      setCancelRequested(true);
      setActionMessage(
        response.message || '已提交中止请求，运行会在当前节点结束后停止'
      );
    } catch (error) {
      setActionError(error instanceof Error ? error.message : '中止运行失败');
    } finally {
      setCancelLoading(false);
    }
  };

  const handleDelete = async () => {
    if (isDeleting || isSaving || isRunning) {
      return;
    }

    if (!window.confirm(`确定删除工作流“${workflowName}”吗？`)) {
      return;
    }

    setIsDeleting(true);
    setActionError('');
    setActionMessage('');

    try {
      await onDelete();
    } catch (error) {
      setActionError(error instanceof Error ? error.message : '删除工作流失败');
      setIsDeleting(false);
    }
  };
  // 添加节点
  const addNode = (type: WorkflowNodeKind) => {
    const id = `node-${Date.now()}`;
    const newNode = {
      id,
      type,
      position: {
        x: 150 + Math.random() * 300,
        y: 280 + Math.random() * 150
      },
      data: createDefaultNodeData(type)
    } as WorkflowNodeType;

    setNodes((currentNodes) => [...currentNodes, newNode]);
    setShowNodeMenu(false);
  };

  return (
    <div className="workflow-editor" style={editorStyle}>
      {/* 顶部 Header */}
      <header className="workflow-header">
        <div className="workflow-header__info">
          <Button
            type="text"
            className="workflow-back-button"
            onClick={handleRequestBack}
            icon={<ArrowLeftOutlined />}
            aria-label="返回工作流列表"
            title="返回工作流列表"
          />

          {isEditingName ? (
            <Input
              className="workflow-name-input"
              value={workflowName}
              onChange={(event) => setWorkflowName(event.target.value)}
              onKeyDown={(event) => {
                if (event.key === 'Enter') {
                  setIsEditingName(false);
                }
                if (event.key === 'Escape') {
                  setIsEditingName(false);
                }
              }}
              autoFocus
              aria-label="工作流名称"
            />
          ) : (
            <strong className="workflow-name-title">{workflowName || '未命名工作流'}</strong>
          )}

          <Button
            type="text"
            className="workflow-name-edit-button"
            onClick={() => setIsEditingName((editing) => !editing)}
            icon={isEditingName ? <CheckOutlined /> : <EditOutlined />}
            aria-label={isEditingName ? '完成编辑' : '编辑工作流名称'}
            title={isEditingName ? '完成' : '编辑工作流名称'}
          />
        </div>

        <div className="workflow-header-actions">
          <Button
            icon={<HistoryOutlined />}
            onClick={() => {
              if (isDirty) {
                setActionError('请先保存当前修改后再查看运行记录');
                return;
              }
              if (!isSaving && !isRunning) {
                navigate(`/app/workflow-runs?workflowId=${encodeURIComponent(workflow.workflowId)}`);
              }
            }}
            disabled={isSaving || isRunning || isDeleting}
          >
            运行记录
          </Button>
          {runResult && (
            <Button onClick={() => setRunResultOpen(true)}>运行详情</Button>
          )}
          {runResult?.status === 'running' && activeRunId && (
            <Button
              type="primary"
              danger
              loading={cancelLoading}
              disabled={cancelRequested}
              onClick={() => void handleCancelRun()}
            >
              {cancelRequested ? '正在中止' : '中止运行'}
            </Button>
          )}
          <Button
            type="primary"
            onClick={handleOpenRunDialog}
            icon={<PlayCircleOutlined />}
            loading={isRunning}
            disabled={isRunning || isSaving || isDeleting}
          >
            {isRunning ? '运行中' : '运行'}
          </Button>
          <Button
            icon={<SendOutlined />}
            onClick={openPublish}
            disabled={isSaving || isRunning || isDeleting}
          >
            发布
          </Button>
          <Button onClick={openVersions} disabled={isSaving || isDeleting}>
            版本记录
          </Button>
          <Button
            onClick={handleSave}
            icon={<SaveOutlined />}
            loading={isSaving}
            disabled={!isDirty || isSaving || isRunning || isDeleting}
          >
            {isSaving ? '保存中' : isDirty ? '保存' : '已保存'}
          </Button>
          <Button
            danger
            onClick={handleDelete}
            icon={<DeleteOutlined />}
            loading={isDeleting}
            disabled={isSaving || isRunning || isDeleting}
          >
            {isDeleting ? '删除中' : '删除'}
          </Button>
        </div>
      </header>

      {actionMessage && !actionError && (
        <div className="workflow-action-status workflow-action-status--success" role="status">
          {actionMessage}
        </div>
      )}

      {actionError && <ErrorToast message={actionError} onDismiss={() => setActionError('')} />}

      {/* 主画布 */}
      <main className="workflow-canvas">
        <WorkflowNodeActionsContext.Provider
          value={{
            onDelete: deleteNode,
            onSelectNode: selectNodeById,
            onCreateLoopBody: upsertLoopBody,
            onRemoveLoopBody: removeLoopBody
          }}
        >
          <ReactFlow
            nodes={renderNodes}
            edges={renderEdges}
            onNodesChange={handleNodesChange}
            onEdgesChange={onEdgesChange}
            onConnect={onConnect}
            isValidConnection={isValidConnection}
            onNodeClick={(_, node) => {
              setSelectedNode(node as WorkflowNodeType);
            }}
            deleteKeyCode={['Backspace', 'Delete']}
            nodeTypes={nodeTypes}
            fitView
          >
            <Background
              variant={BackgroundVariant.Dots}
              gap={14}
              size={1.5}
              color={token.colorBorderSecondary}
            />

            <Controls />

            {showMiniMap && <MiniMap pannable zoomable />}
          </ReactFlow>
        </WorkflowNodeActionsContext.Provider>

        {panelNode && (
          <NodeConfigPanel
            node={panelNode}
            title={
              panelNode.data.label ??
              nodeTitles[panelNode.type] ??
              panelNode.type
            }
            onUpdate={updateNodeData}
            onClose={() => setSelectedNode(null)}
            onSelectNode={selectNodeById}
            onCreateLoopBody={upsertLoopBody}
            onRemoveLoopBody={removeLoopBody}
            loopBodyNode={
              panelNode.type === 'loop'
                ? nodes.find(
                    (node) =>
                      node.id === (panelNode.data as LoopNodeData).bodyNode
                  ) ?? null
                : undefined
            }
          />
        )}

        {/* 底部悬浮工具栏 */}
        <div className="workflow-toolbar" role="toolbar" aria-label="画布工具">
          {showNodeMenu && (
            <div className="workflow-node-menu">
              <Input
                className="workflow-node-menu__search"
                value={nodeSearch}
                allowClear
                prefix={<SearchOutlined />}
                placeholder="搜索节点名称或功能"
                onChange={(event) => setNodeSearch(event.target.value)}
              />

              <div
                className="workflow-node-menu__categories"
                role="tablist"
                aria-label="节点分类"
              >
                {NODE_LIBRARY_CATEGORIES.map((category) => (
                  <button
                    key={category.key}
                    type="button"
                    role="tab"
                    aria-selected={nodeCategory === category.key}
                    className={`workflow-node-menu__category${
                      nodeCategory === category.key
                        ? ' workflow-node-menu__category--active'
                        : ''
                    }`}
                    onClick={() => setNodeCategory(category.key)}
                  >
                    {category.label}
                  </button>
                ))}
              </div>

              <div className="workflow-node-menu__list">
                {visibleNodeLibraryItems.map((item) => (
                  <button
                    key={item.type}
                    type="button"
                    className="workflow-node-menu__item"
                    disabled={!item.enabled}
                    title={item.enabled ? item.description : '后端执行能力暂未开放'}
                    onClick={() => {
                      if (item.enabled) addNode(item.type);
                    }}
                  >
                    <span className="node-menu-icon">{nodeLibraryIcon(item.icon)}</span>
                    <span className="workflow-node-menu__content">
                      <strong>{item.name}</strong>
                      <span>{item.description}</span>
                    </span>
                  </button>
                ))}

                {visibleNodeLibraryItems.length === 0 && (
                  <div className="workflow-node-menu__empty">
                    没有匹配的节点
                  </div>
                )}
              </div>
            </div>
          )}

          <button
            type="button"
            className="workflow-toolbar__button workflow-toolbar__button--primary"
            onClick={() => setShowNodeMenu((prev) => !prev)}
            aria-expanded={showNodeMenu}
          >
            <PlusOutlined />
            添加节点
          </button>

          <button
            type="button"
            className={`workflow-toolbar__button ${
              showMiniMap ? 'workflow-toolbar__button--active' : ''
            }`}
            onClick={() => setShowMiniMap((prev) => !prev)}
            aria-pressed={showMiniMap}
          >
            <svg className="toolbar-thumbnail-icon" viewBox="0 0 24 24" aria-hidden="true">
              <rect x="4" y="4" width="6" height="6" rx="1" />
              <rect x="14" y="4" width="6" height="6" rx="1" />
              <rect x="4" y="14" width="6" height="6" rx="1" />
              <rect x="14" y="14" width="6" height="6" rx="1" />
            </svg>
            缩略图
          </button>
        </div>
      </main>

      <Modal
        title="有未保存的更改"
        open={exitDialogOpen}
        centered
        width={440}
        maskClosable={!isSaving}
        closable={!isSaving}
        keyboard={!isSaving}
        onCancel={() => {
          if (!isSaving) setExitDialogOpen(false);
        }}
        footer={[
          <Button key="cancel" disabled={isSaving} onClick={() => setExitDialogOpen(false)}>
            取消
          </Button>,
          <Button key="discard" danger disabled={isSaving} onClick={handleDiscardAndExit}>
            放弃更改
          </Button>,
          <Button
            key="save"
            type="primary"
            loading={isSaving}
            onClick={() => void handleSaveAndExit()}
          >
            保存并退出
          </Button>
        ]}
      >
        <p>当前工作流有尚未保存的修改。是否保存后再退出？</p>
      </Modal>

      {runDialogInputs && (
        <RunParametersDialog
          inputs={runDialogInputs}
          running={isRunning}
          onCancel={() => {
            if (!isRunning) {
              setRunDialogInputs(null);
            }
          }}
          onSubmit={handleRunWorkflow}
        />
      )}

      {runResultOpen && runResult && (
        <RunResultPanel result={runResult} onClose={() => setRunResultOpen(false)} />
      )}

      <WorkflowPublishModal
        open={publishOpen}
        workflowName={workflowName}
        loading={publishLoading}
        error={publishError}
        result={publishResult}
        onCancel={() => setPublishOpen(false)}
        onConfirm={(note) => void handlePublish(note)}
        onShowVersions={() => {
          setPublishOpen(false);
          openVersions();
        }}
      />

      <WorkflowVersionsDrawer
        open={versionsOpen}
        loading={versionsLoading}
        error={versionsError}
        data={versionsData}
        onClose={() => setVersionsOpen(false)}
        onRetry={() => void loadVersions()}
      />
    </div>
  );
}

export default WorkflowEditor;
