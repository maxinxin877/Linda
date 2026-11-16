import { createContext, useContext, useState, type ReactNode } from "react";
import {
  ApiOutlined,
  AppstoreOutlined,
  CheckOutlined,
  CheckCircleFilled,
  ClockCircleOutlined,
  CloseCircleFilled,
  CopyOutlined,
  DatabaseOutlined,
  FlagOutlined,
  EditOutlined,
  LoadingOutlined,
  MinusCircleOutlined,
  MinusOutlined,
  NodeIndexOutlined,
  PlayCircleOutlined,
  RobotOutlined,
  StopOutlined,
} from "@ant-design/icons";
import { Handle, Position, type NodeProps } from "@xyflow/react";
import type {
  ConditionNodeData,
  EndNodeData,
  KnowledgeNodeData,
  LlmNodeData,
  PluginNodeData,
  StartNodeData,
  WorkflowNode as WorkflowNodeType,
  WorkflowNodeData,
  WorkflowNodeType as WorkflowNodeKind,
} from "../../types/workflow";
import type { WorkflowVisualStatus } from "../../utils/workflowRunResult";
import { pluginIcon } from "../plugin/pluginIcons";

export type WorkflowNodeRunState = {
  status: WorkflowVisualStatus;
  durationMs?: number;
  errorMessage?: unknown;
};

export const WorkflowNodeActionsContext = createContext<
  ((nodeId: string) => void) | null
>(null);

const nodeTitles: Record<WorkflowNodeKind, string> = {
  start: "开始",
  llm: "大模型",
  knowledge: "知识库",
  plugin: "插件",
  condition: "条件判断",
  http: "HTTP 请求",
  assign: "变量赋值",
  end: "结束",
};

const statusLabels: Record<WorkflowVisualStatus, string> = {
  idle: "未开始",
  pending: "等待执行",
  running: "运行中",
  success: "已完成",
  failed: "执行失败",
  skipped: "未执行",
};

function getNodeIcon(type: WorkflowNodeKind, data: WorkflowNodeData): ReactNode {
  if (type === "start") return <PlayCircleOutlined />;
  if (type === "llm") return <RobotOutlined />;
  if (type === "knowledge") return <DatabaseOutlined />;
  if (type === "plugin") {
    return pluginIcon({
      name:
        "toolName" in data && typeof data.toolName === "string"
          ? data.toolName
          : undefined,
    });
  }
  if (type === "condition") return <NodeIndexOutlined />;
  if (type === "http") return <ApiOutlined />;
  if (type === "assign") return <EditOutlined />;
  if (type === "end") return <FlagOutlined />;
  return <AppstoreOutlined />;
}

function getNodeSummary(
  type: WorkflowNodeKind,
  data: WorkflowNodeData,
): { inputs: string[]; outputs: string[]; detail?: string } {
  if (type === "start") {
    const startData = data as StartNodeData;
    return {
      inputs: [],
      outputs: startData.inputs.map((field) => field.name).slice(0, 3),
    };
  }

  if (type === "llm") {
    const llmData = data as LlmNodeData;
    return {
      inputs:
        llmData.inputs?.map((field) => field.name).slice(0, 3) ??
        (llmData.userPrompt ? ["用户提示词"] : []),
      outputs: llmData.outputs.map((field) => field.name).slice(0, 3),
      detail: llmData.model || undefined,
    };
  }

  if (type === "knowledge") {
    const knowledgeData = data as KnowledgeNodeData;
    return {
      inputs: [
        ...(knowledgeData.query ? [`查询：${knowledgeData.query}`] : []),
        ...(knowledgeData.inputs?.map((field) => field.name).slice(0, 2) ?? []),
      ].slice(0, 3),
      outputs: (knowledgeData.outputs ?? [])
        .map((field) => field.name)
        .slice(0, 3),
      detail: knowledgeData.topK ? `Top ${knowledgeData.topK}` : undefined,
    };
  }

  if (type === "plugin") {
    const pluginData = data as PluginNodeData;
    return {
      inputs: pluginData.inputs.map((field) => field.name).slice(0, 3),
      outputs: pluginData.outputs.map((field) => field.name).slice(0, 3),
      detail: pluginData.toolName || undefined,
    };
  }

  if (type === "end") {
    const endData = data as EndNodeData;
    return {
      inputs: [],
      outputs: endData.outputs.map((field) => field.name).slice(0, 3),
    };
  }

  if (type === "condition") {
    const conditionData = data as ConditionNodeData;
    return {
      inputs: conditionData.left ? [`判断：${conditionData.left}`] : [],
      outputs: ["true", "false"],
      detail: conditionData.op,
    };
  }

  return { inputs: [], outputs: [] };
}

export default function WorkflowNode({
  id,
  data,
  type,
}: NodeProps<WorkflowNodeType>) {
  const runState =
    (data as WorkflowNodeData & { __workflowRuntime?: WorkflowNodeRunState })
      .__workflowRuntime ?? { status: "idle" };
  const onDelete = useContext(WorkflowNodeActionsContext);
  /*
   * 预置的开始/结束节点（data.pinned）只允许拖动、不允许删除：
   * 它们承担整条链路唯一的输入起点/输出终点，删掉就没有可运行的骨架了。
   * 键盘 Delete 走 React Flow 的 node.deletable（在 WorkflowEditor 里下发），
   * 这里只管把节点头部那个「—」按钮藏掉，不额外改版式。
   */
  const pinned = "pinned" in data && data.pinned === true;
  const [iconFailed, setIconFailed] = useState(false);
  const [copied, setCopied] = useState(false);
  const summary = getNodeSummary(type, data);
  const title = data.label ?? nodeTitles[type] ?? type;
  const iconUrl =
    type === "plugin" && "iconUrl" in data && typeof data.iconUrl === "string"
      ? data.iconUrl
      : undefined;

  const copyNodeId = async () => {
    try {
      await navigator.clipboard.writeText(id);
    } catch {
      const input = document.createElement("textarea");
      input.value = id;
      input.style.position = "fixed";
      input.style.opacity = "0";
      document.body.appendChild(input);
      input.select();
      document.execCommand("copy");
      input.remove();
    }
    setCopied(true);
    window.setTimeout(() => setCopied(false), 1500);
  };

  return (
    <article
      className={`workflow-node workflow-node--${type} workflow-node--${runState.status}`}
      aria-label={`${title}，${statusLabels[runState.status]}`}
    >
      <Handle
        type="target"
        position={Position.Left}
        className="workflow-node__handle"
      />

      <header className="workflow-node__header">
        <div className="workflow-node__avatar" aria-hidden="true">
          {iconUrl && !iconFailed ? (
            <img src={iconUrl} alt="" onError={() => setIconFailed(true)} />
          ) : (
            getNodeIcon(type, data)
          )}
        </div>

        <div className="workflow-node__heading">
          <strong>{title}</strong>
          <div className="workflow-node__id">
            <span>ID：{id}</span>
            <button
              type="button"
              className="workflow-node__copy-id nodrag nopan"
              aria-label={copied ? "节点 ID 已复制" : "复制节点 ID"}
              title={copied ? "已复制" : "复制节点 ID"}
              onPointerDown={(event) => event.stopPropagation()}
              onMouseDown={(event) => event.stopPropagation()}
              onDoubleClick={(event) => event.stopPropagation()}
              onKeyDown={(event) => event.stopPropagation()}
              onClick={(event) => {
                event.stopPropagation();
                void copyNodeId();
              }}
            >
              {copied ? <CheckOutlined /> : <CopyOutlined />}
            </button>
          </div>
        </div>

        <div className="workflow-node__actions">
          {onDelete && !pinned && (
            <button
              type="button"
              className="workflow-node__delete nodrag nopan"
              aria-label="删除节点"
              title="删除节点"
              onPointerDown={(event) => event.stopPropagation()}
              onMouseDown={(event) => event.stopPropagation()}
              onClick={(event) => {
                event.stopPropagation();
                onDelete(id);
              }}
            >
              <MinusOutlined />
            </button>
          )}
        </div>
      </header>

      <div className="workflow-node__meta">
        <span
          className="workflow-node__status"
          title={statusLabels[runState.status]}
          aria-label={statusLabels[runState.status]}
        >
          <span className="workflow-node__status-icon">
            {runState.status === "running" ? (
              <LoadingOutlined spin />
            ) : runState.status === "success" ? (
              <CheckCircleFilled />
            ) : runState.status === "failed" ? (
              <CloseCircleFilled />
            ) : runState.status === "pending" ? (
              <ClockCircleOutlined />
            ) : runState.status === "skipped" ? (
              <StopOutlined />
            ) : (
              <MinusCircleOutlined />
            )}
          </span>
          {statusLabels[runState.status]}
        </span>
        {summary.detail && <span title={summary.detail}>{summary.detail}</span>}
        {runState.durationMs !== undefined && (
          <span>{formatDuration(runState.durationMs)}</span>
        )}
      </div>

      {(summary.inputs.length > 0 || summary.outputs.length > 0) && (
        <div className="workflow-node__io">
          {summary.inputs.length > 0 && (
            <div className="workflow-node__io-group">
              <span className="workflow-node__io-label">输入</span>
              <div className="workflow-node__io-items">
                {summary.inputs.map((item) => (
                  <span key={item} title={item}>
                    {item}
                  </span>
                ))}
              </div>
            </div>
          )}
          {summary.outputs.length > 0 && (
            <div className="workflow-node__io-group">
              <span className="workflow-node__io-label">输出</span>
              <div className="workflow-node__io-items">
                {summary.outputs.map((item) => (
                  <span key={item} title={item}>
                    {item}
                  </span>
                ))}
              </div>
            </div>
          )}
        </div>
      )}

      {type === "condition" ? (
        <>
          <Handle
            id="true"
            type="source"
            position={Position.Right}
            className="workflow-node__handle workflow-node__handle--true"
          />
          <Handle
            id="false"
            type="source"
            position={Position.Right}
            className="workflow-node__handle workflow-node__handle--false"
          />
          <span className="workflow-node__branch-label workflow-node__branch-label--true">是</span>
          <span className="workflow-node__branch-label workflow-node__branch-label--false">否</span>
        </>
      ) : (
        <Handle
          type="source"
          position={Position.Right}
          className="workflow-node__handle"
        />
      )}
    </article>
  );
}

function formatDuration(value: number): string {
  return value >= 1000 ? `${(value / 1000).toFixed(1)}s` : `${value}ms`;
}
