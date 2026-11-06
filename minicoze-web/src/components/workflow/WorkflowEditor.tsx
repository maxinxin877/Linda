import { useCallback, useState } from "react";
import {
  ArrowLeftOutlined,
  CheckOutlined,
  DeleteOutlined,
  EditOutlined,
  PlayCircleOutlined,
  SaveOutlined,
} from "@ant-design/icons";
import { Button, Input } from "antd";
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
  type NodeTypes,
} from "@xyflow/react";
import { serializeWorkflowDefinition } from "../../utils/workflowSerializer";
import ErrorToast from "../status/ErrorToast";
import NodeConfigPanel from "./NodeConfigPanel";
import RunParametersDialog from "./RunParametersDialog";
import RunResultPanel from "./RunResultPanel";
import WorkflowNode from "./WorkflowNode";
import type {
  RunWorkflowPayload,
  WorkflowEdge,
  WorkflowNode as WorkflowNodeType,
  WorkflowNodeData,
  WorkflowNodeType as WorkflowNodeKind,
  WorkflowInputField,
  WorkflowRecord,
  WorkflowRunResultState,
  WorkflowUpdatePayload,
} from "../../types/workflow";
import "@xyflow/react/dist/style.css";
import "../../styles/workflow/editor.css";

const nodeTitles: Record<WorkflowNodeKind, string> = {
  start: "开始",
  llm: "大模型",
  knowledge: "知识库",
  plugin: "插件",
  end: "结束",
};

type WorkflowEditorProps = {
  workflow: WorkflowRecord;
  onBack: () => void;
  onSave: (payload: WorkflowUpdatePayload) => Promise<WorkflowRecord>;
  onRun: (payload: RunWorkflowPayload) => Promise<unknown>;
  onDelete: () => Promise<void>;
};

function createSnapshot(
  name: string,
  description: string,
  status: string,
  definition: ReturnType<typeof serializeWorkflowDefinition>,
) {
  return JSON.stringify({
    name,
    description,
    status,
    definition,
  });
}

function WorkflowEditor({
  workflow,
  onBack,
  onSave,
  onRun,
  onDelete,
}: WorkflowEditorProps) {
  const [isEditingName, setIsEditingName] = useState(false);

  // 控制缩略图显示
  const [showMiniMap, setShowMiniMap] = useState(false);

  // 控制添加节点菜单显示
  const [showNodeMenu, setShowNodeMenu] = useState(false);

  const [workflowName, setWorkflowName] = useState(workflow.name);
  const [nodes, setNodes, onNodesChange] = useNodesState<WorkflowNodeType>(
    workflow.definition.nodes,
  );
  const [selectedNode, setSelectedNode] = useState<WorkflowNodeType | null>(
    null,
  );
  const [edges, setEdges, onEdgesChange] = useEdgesState<WorkflowEdge>(
    workflow.definition.edges,
  );
  const workflowDescription = workflow.description;
  const workflowStatus = workflow.status ?? "draft";
  const [savedSnapshot, setSavedSnapshot] = useState(() =>
    createSnapshot(
      workflow.name,
      workflow.description,
      workflowStatus,
      workflow.definition,
    ),
  );
  const [isSaving, setIsSaving] = useState(false);
  const [isRunning, setIsRunning] = useState(false);
  const [isDeleting, setIsDeleting] = useState(false);
  const [actionMessage, setActionMessage] = useState("");
  const [actionError, setActionError] = useState("");
  const [runDialogInputs, setRunDialogInputs] = useState<
    WorkflowInputField[] | null
  >(null);
  const [runResult, setRunResult] = useState<WorkflowRunResultState | null>(
    null,
  );
  const [runResultOpen, setRunResultOpen] = useState(false);
  const currentDefinition = serializeWorkflowDefinition(nodes, edges);
  const currentSnapshot = createSnapshot(
    workflowName,
    workflowDescription,
    workflowStatus,
    currentDefinition,
  );
  const isDirty = currentSnapshot !== savedSnapshot;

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
                  [field]: value,
                } as WorkflowNodeData,
              }
            : node,
        ) as WorkflowNodeType[],
    );

    setSelectedNode((currentNode) =>
      currentNode && currentNode.id === nodeId
        ? ({
            ...currentNode,
            data: {
              ...currentNode.data,
              [field]: value,
            } as WorkflowNodeData,
          } as WorkflowNodeType)
        : currentNode,
    );
  };
  const onConnect = useCallback(
    (connection: Connection) => {
      setEdges((currentEdges) => addEdge(connection, currentEdges));
    },
    [setEdges],
  );

  const handleSave = async () => {
    if (isSaving || isRunning || isDeleting) {
      return;
    }

    const name = workflowName.trim();

    if (!name) {
      setActionError("工作流名称不能为空");
      return;
    }

    const payload: WorkflowUpdatePayload = {
      name,
      description: workflowDescription,
      definition: currentDefinition,
      status: workflowStatus,
    };
    const savedAtStart = createSnapshot(
      name,
      workflowDescription,
      workflowStatus,
      payload.definition,
    );

    setWorkflowName(name);
    setIsSaving(true);
    setActionError("");
    setActionMessage("");

    try {
      await onSave(payload);
      setSavedSnapshot(savedAtStart);
      setActionMessage("保存成功");
    } catch (error) {
      setActionError(error instanceof Error ? error.message : "保存工作流失败");
    } finally {
      setIsSaving(false);
    }
  };

  const handleOpenRunDialog = () => {
    if (isRunning || isSaving || isDeleting) {
      return;
    }

    if (isDirty) {
      setActionError("请先保存当前修改后再运行工作流");
      return;
    }

    const startNodes = nodes.filter((node) => node.type === "start");

    if (startNodes.length === 0) {
      setActionError("未找到开始节点，无法运行工作流");
      return;
    }

    if (startNodes.length > 1) {
      setActionError("当前运行仅支持一个开始节点");
      return;
    }

    setActionError("");
    setActionMessage("");
    setRunResult(null);
    setRunResultOpen(false);
    setRunDialogInputs(startNodes[0].data.inputs);
  };

  const handleRunWorkflow = async (inputParams: Record<string, unknown>) => {
    if (isRunning || isSaving || isDeleting) {
      return;
    }

    setIsRunning(true);
    setActionError("");
    setActionMessage("");
    setRunDialogInputs(null);
    setRunResult({ status: "running" });
    setRunResultOpen(true);

    try {
      const result = await onRun({
        workflowId: workflow.workflowId,
        toolCallId: `call_${Date.now()}`,
        inputParams,
      });
      setRunResult({ status: "success", data: result });
      setActionMessage("运行请求已完成");
    } catch (error) {
      setRunResult({
        status: "error",
        error: error instanceof Error ? error.message : "运行工作流失败",
      });
    } finally {
      setIsRunning(false);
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
    setActionError("");
    setActionMessage("");

    try {
      await onDelete();
    } catch (error) {
      setActionError(error instanceof Error ? error.message : "删除工作流失败");
      setIsDeleting(false);
    }
  };
  // 添加节点
  const addNode = (type: WorkflowNodeKind) => {
    const id = `node-${Date.now()}`;

    const nodeConfig: Record<WorkflowNodeKind, WorkflowNodeData> = {
      start: {
        inputs: [],
      },
      llm: {
        model: "deepseek-v4-pro",
        systemPrompt: "",
        userPrompt: "",
        outputs: [
          {
            name: "output",
            type: "string",
          },
        ],
      },
      knowledge: {
        kbId: undefined,
        query: "",
        topK: 5,
        minScore: 0.5,
        inputs: [],
        outputs: [
          {
            name: "output",
            type: "string",
          },
        ],
      },
      plugin: {
        toolName: "",
        inputs: [],
        outputs: [
          {
            name: "output",
            type: "object",
          },
        ],
      },
      end: {
        outputs: [
          {
            name: "result",
            value: "",
          },
        ],
      },
    };
    const newNode = {
      id,
      type,
      position: {
        x: 150 + Math.random() * 300,
        y: 280 + Math.random() * 150,
      },
      data: nodeConfig[type],
    } as WorkflowNodeType;

    setNodes((currentNodes) => [...currentNodes, newNode]);
    setShowNodeMenu(false);
  };

  const nodeTypes: NodeTypes = {
    start: WorkflowNode,
    llm: WorkflowNode,
    knowledge: WorkflowNode,
    plugin: WorkflowNode,
    end: WorkflowNode,
  };

  return (
    <div className="workflow-editor">
      {/* 顶部 Header */}
      <header className="workflow-header">
        <div className="workflow-header__info">
          <Button
            type="text"
            className="workflow-back-button"
            onClick={onBack}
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
                if (event.key === "Enter") {
                  setIsEditingName(false);
                }
                if (event.key === "Escape") {
                  setIsEditingName(false);
                }
              }}
              autoFocus
              aria-label="工作流名称"
            />
          ) : (
            <strong className="workflow-name-title">
              {workflowName || "未命名工作流"}
            </strong>
          )}

          <Button
            type="text"
            className="workflow-name-edit-button"
            onClick={() => setIsEditingName((editing) => !editing)}
            icon={isEditingName ? <CheckOutlined /> : <EditOutlined />}
            aria-label={isEditingName ? "完成编辑" : "编辑工作流名称"}
            title={isEditingName ? "完成" : "编辑工作流名称"}
          />
        </div>

        <div className="workflow-header-actions">
          <Button
            type="primary"
            onClick={handleOpenRunDialog}
            icon={<PlayCircleOutlined />}
            loading={isRunning}
            disabled={isRunning || isSaving || isDeleting}
          >
            {isRunning ? "运行中" : "运行"}
          </Button>
          <Button
            onClick={handleSave}
            icon={<SaveOutlined />}
            loading={isSaving}
            disabled={!isDirty || isSaving || isRunning || isDeleting}
          >
            {isSaving ? "保存中" : isDirty ? "保存" : "已保存"}
          </Button>
          <Button
            danger
            onClick={handleDelete}
            icon={<DeleteOutlined />}
            loading={isDeleting}
            disabled={isSaving || isRunning || isDeleting}
          >
            {isDeleting ? "删除中" : "删除"}
          </Button>
        </div>
      </header>

      {actionMessage && !actionError && (
        <div
          className="workflow-action-status workflow-action-status--success"
          role="status"
        >
          {actionMessage}
        </div>
      )}

      {actionError && (
        <ErrorToast
          message={actionError}
          onDismiss={() => setActionError("")}
        />
      )}

      {/* 主画布 */}
      <main className="workflow-canvas">
        <ReactFlow
          nodes={nodes}
          edges={edges}
          onNodesChange={onNodesChange}
          onEdgesChange={onEdgesChange}
          onConnect={onConnect}
          onNodeClick={(_, node) => {
            setSelectedNode(node as WorkflowNodeType);
          }}
          deleteKeyCode={["Backspace", "Delete"]}
          nodeTypes={nodeTypes}
          fitView
        >
          {/* 浅色网点背景 */}
          <Background
            variant={BackgroundVariant.Dots}
            gap={16}
            size={1}
            color="#dfe3dc"
          />

          {/* 画布控制器 */}
          <Controls />

          {/* 按钮控制缩略图 */}
          {showMiniMap && <MiniMap pannable zoomable />}
        </ReactFlow>

        {selectedNode && (
          <NodeConfigPanel
            node={selectedNode}
            title={selectedNode.data.label ?? nodeTitles[selectedNode.type]}
            onUpdate={updateNodeData}
            onClose={() => setSelectedNode(null)}
          />
        )}

        {/* 底部工具栏 */}
        <div className="workflow-toolbar">
          {/* 添加节点菜单：默认隐藏 */}
          {showNodeMenu && (
            <div className="workflow-node-menu">
              <button
                className="workflow-node-menu__item"
                onClick={() => addNode("start")}
              >
                <span className="node-menu-icon">S</span>
                <span>开始节点</span>
              </button>

              <button
                className="workflow-node-menu__item"
                onClick={() => addNode("llm")}
              >
                <span className="node-menu-icon">L</span>
                <span>LLM节点</span>
              </button>

              <button
                className="workflow-node-menu__item"
                onClick={() => addNode("knowledge")}
              >
                <span className="node-menu-icon">K</span>
                <span>知识库节点</span>
              </button>

              <button
                className="workflow-node-menu__item"
                onClick={() => addNode("plugin")}
              >
                <span className="node-menu-icon">P</span>
                <span>插件节点</span>
              </button>

              <button
                className="workflow-node-menu__item"
                onClick={() => addNode("end")}
              >
                <span className="node-menu-icon">E</span>
                <span>结束节点</span>
              </button>
            </div>
          )}

          {/* 添加节点按钮：始终显示 */}
          <button
            className="workflow-toolbar__button workflow-toolbar__button--primary"
            onClick={() => setShowNodeMenu((prev) => !prev)}
          >
            <svg
              className="toolbar-plus"
              viewBox="0 0 24 24"
              aria-hidden="true"
            >
              <path d="M12 5v14M5 12h14" />
            </svg>
            添加节点
          </button>

          {/* 缩略图按钮：始终显示 */}
          <button
            className={`workflow-toolbar__button ${
              showMiniMap ? "workflow-toolbar__button--active" : ""
            }`}
            onClick={() => setShowMiniMap((prev) => !prev)}
          >
            <svg
              className="toolbar-thumbnail-icon"
              viewBox="0 0 24 24"
              aria-hidden="true"
            >
              <rect x="4" y="4" width="6" height="6" rx="1" />
              <rect x="14" y="4" width="6" height="6" rx="1" />
              <rect x="4" y="14" width="6" height="6" rx="1" />
              <rect x="14" y="14" width="6" height="6" rx="1" />
            </svg>
            缩略图
          </button>
        </div>
      </main>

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
        <RunResultPanel
          result={runResult}
          onClose={() => setRunResultOpen(false)}
        />
      )}
    </div>
  );
}

export default WorkflowEditor;
