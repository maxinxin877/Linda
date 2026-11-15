import { useCallback, useEffect, useRef, useState, type CSSProperties } from 'react';
import {
  ArrowLeftOutlined,
  CheckOutlined,
  DeleteOutlined,
  EditOutlined,
  HistoryOutlined,
  PlayCircleOutlined,
  PlusOutlined,
  SaveOutlined
} from '@ant-design/icons';
import { useNavigate } from 'react-router-dom';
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
  type Connection,
  type NodeTypes
} from '@xyflow/react';
import { serializeWorkflowDefinition } from '../../utils/workflowSerializer';
import { WorkflowApiError } from '../../api/workflow';
import ErrorToast from '../status/ErrorToast';
import NodeConfigPanel from './NodeConfigPanel';
import RunParametersDialog from './RunParametersDialog';
import RunResultPanel from './RunResultPanel';
import WorkflowNode, {
  WorkflowNodeActionsContext,
  type WorkflowNodeRunState,
} from './WorkflowNode';
import type {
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
  end: '结束'
};

const nodeTypes: NodeTypes = {
  start: WorkflowNode,
  llm: WorkflowNode,
  knowledge: WorkflowNode,
  plugin: WorkflowNode,
  end: WorkflowNode
};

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
  const [showMiniMap, setShowMiniMap] = useState(false);

  const [workflowName, setWorkflowName] = useState(workflow.name);
  const [nodes, setNodes, onNodesChange] = useNodesState<WorkflowNodeType>(
    workflow.definition.nodes
  );
  const [selectedNode, setSelectedNode] = useState<WorkflowNodeType | null>(null);
  const [edges, setEdges, onEdgesChange] = useEdgesState<WorkflowEdge>(workflow.definition.edges);
  const workflowDescription = workflow.description;
  const workflowStatus = workflow.status ?? 'draft';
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
  const [exitDialogOpen, setExitDialogOpen] = useState(false);
  const runAbortRef = useRef<AbortController | null>(null);
  const runSequenceRef = useRef(0);
  const currentDefinition = serializeWorkflowDefinition(nodes, edges);
  const currentSnapshot = createSnapshot(
    workflowName,
    workflowDescription,
    workflowStatus,
    currentDefinition
  );
  const isDirty = currentSnapshot !== savedSnapshot;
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
  const renderNodes = nodes.map((node) => ({
    ...node,
    // 预置端点只允许拖动，不允许删除：deletable 是 React Flow 原生字段，
    // 置 false 后 Backspace/Delete 选中删除也会被拦下（拖拽不受影响）。
    ...(isPinnedNode(node) ? { deletable: false } : {}),
    data: {
      ...node.data,
      __workflowRuntime: nodeRunStates[node.id]
    }
  })) as WorkflowNodeType[];

  const renderEdges = edges.map((edge) => {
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
  const onConnect = useCallback(
    (connection: Connection) => {
      setEdges((currentEdges) => addEdge(connection, currentEdges));
    },
    [setEdges]
  );

  const deleteNode = useCallback(
    (nodeId: string) => {
      // 兜底：即使按钮/快捷键漏网，也不允许删掉预置的开始/结束节点
      if (nodes.some((node) => node.id === nodeId && isPinnedNode(node))) {
        return;
      }

      setNodes((currentNodes) => currentNodes.filter((node) => node.id !== nodeId));
      setEdges((currentEdges) =>
        currentEdges.filter((edge) => edge.source !== nodeId && edge.target !== nodeId)
      );
      setSelectedNode((currentNode) =>
        currentNode?.id === nodeId ? null : currentNode
      );
    },
    [nodes, setEdges, setNodes]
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
          setRunResult({
            status: 'running',
            data: snapshot.data,
            traceId: snapshot.traceId
          });
        },
        controller.signal
      );
      if (runSequenceRef.current !== sequence) return;
      const summary = summarizeWorkflowRunResult(result.data);

      if (summary.success === false) {
        const error = summary.errorMessage || '工作流执行失败';
        setRunResult({
          status: 'error',
          error,
          data: result.data,
          traceId: result.traceId
        });
        setActionError(error);
      } else {
        setRunResult({
          status: 'success',
          data: result.data,
          traceId: result.traceId
        });
        setActionMessage('工作流运行完成');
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

    const nodeConfig: Record<WorkflowNodeKind, WorkflowNodeData> = {
      start: {
        inputs: []
      },
      llm: {
        model: '',
        systemPrompt: '',
        userPrompt: '',
        outputs: [
          {
            name: 'output',
            type: 'string'
          }
        ]
      },
      knowledge: {
        kbId: undefined,
        query: '',
        topK: 5,
        minScore: 0.5,
        inputs: [],
        outputs: [
          {
            name: 'output',
            type: 'string'
          }
        ]
      },
      plugin: {
        toolName: '',
        inputs: [],
        outputs: [
          {
            name: 'output',
            type: 'object'
          }
        ]
      },
      end: {
        outputs: [
          {
            name: 'result',
            value: ''
          }
        ]
      }
    };
    const newNode = {
      id,
      type,
      position: {
        x: 150 + Math.random() * 300,
        y: 280 + Math.random() * 150
      },
      data: nodeConfig[type]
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
                navigate('/app/workflow-runs');
              }
            }}
            disabled={isSaving || isRunning || isDeleting}
          >
            运行记录
          </Button>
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
        <WorkflowNodeActionsContext.Provider value={deleteNode}>
          <ReactFlow
            nodes={renderNodes}
            edges={renderEdges}
            onNodesChange={onNodesChange}
            onEdgesChange={onEdgesChange}
            onConnect={onConnect}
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

        {selectedNode && (
          <NodeConfigPanel
            node={selectedNode}
            title={selectedNode.data.label ?? nodeTitles[selectedNode.type]}
            onUpdate={updateNodeData}
            onClose={() => setSelectedNode(null)}
          />
        )}

        {/* 底部悬浮工具栏 */}
        <div className="workflow-toolbar" role="toolbar" aria-label="画布工具">
          {showNodeMenu && (
            <div className="workflow-node-menu">
              <button className="workflow-node-menu__item" onClick={() => addNode('start')}>
                <span className="node-menu-icon">S</span>
                <span>开始节点</span>
              </button>

              <button className="workflow-node-menu__item" onClick={() => addNode('llm')}>
                <span className="node-menu-icon">L</span>
                <span>LLM节点</span>
              </button>

              <button className="workflow-node-menu__item" onClick={() => addNode('knowledge')}>
                <span className="node-menu-icon">K</span>
                <span>知识库节点</span>
              </button>

              <button className="workflow-node-menu__item" onClick={() => addNode('plugin')}>
                <span className="node-menu-icon">P</span>
                <span>插件节点</span>
              </button>

              <button className="workflow-node-menu__item" onClick={() => addNode('end')}>
                <span className="node-menu-icon">E</span>
                <span>结束节点</span>
              </button>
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
    </div>
  );
}

export default WorkflowEditor;
