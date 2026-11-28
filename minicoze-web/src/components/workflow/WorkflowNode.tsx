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
import { Dropdown } from "antd";
import type {
  AssignNodeData,
  ConditionNodeData,
  EndNodeData,
  HttpNodeData,
  KnowledgeNodeData,
  LoopNodeData,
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

export type WorkflowNodeActions = {
  onDelete: (nodeId: string) => void;
  onSelectNode: (nodeId: string) => void;
  onCreateLoopBody: (loopId: string, type: WorkflowNodeKind) => void;
  onRemoveLoopBody: (loopId: string) => void;
};

export const WorkflowNodeActionsContext = createContext<WorkflowNodeActions | null>(
  null
);

/** Loop 循环体卡片可以绑定的节点类型（与后端契约一致） */
const LOOP_BODY_TYPES: Array<{ type: WorkflowNodeKind; label: string }> = [
  { type: "llm", label: "大模型" },
  { type: "knowledge", label: "知识库" },
  { type: "plugin", label: "插件" },
  { type: "http", label: "HTTP 请求" },
  { type: "assign", label: "变量赋值" },
];

const nodeTitles: Record<WorkflowNodeKind, string> = {
  start: "开始",
  llm: "大模型",
  knowledge: "知识库",
  plugin: "插件",
  condition: "条件判断",
  http: "HTTP 请求",
  assign: "变量赋值",
  loop: "循环节点",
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

  if (type === "loop") {
    const loopData = data as LoopNodeData;
    return {
      inputs: [],
      outputs: [],
      detail:
        loopData.mode === "count"
          ? `循环 ${loopData.count ?? 0} 次`
          : `遍历 ${loopData.items || "数组"}`,
    };
  }

  return { inputs: [], outputs: [] };
}

/** 只取 URL 的 host 部分做摘要；非法地址原样截断展示，不抛错 */
function hostOf(url?: string): string {
  if (!url) return "";
  try {
    return new URL(url).host;
  } catch {
    return url.length > 24 ? `${url.slice(0, 24)}…` : url;
  }
}

/** 循环体卡片的配置摘要：取该类型节点现有的 detail/输出名，不额外定义字段 */
function bodySummaryText(body: {
  type: WorkflowNodeKind;
  data: WorkflowNodeData;
}): string {
  // 只影响循环体卡片内部摘要，不改主画布上 HTTP / Assign 节点的既有展示
  if (body.type === "http") {
    const httpData = body.data as HttpNodeData;
    const detail = `${httpData.method ?? "GET"} ${hostOf(httpData.url)}`.trim();
    return detail || "HTTP 请求";
  }
  if (body.type === "assign") {
    const count = (body.data as AssignNodeData).assignments?.length ?? 0;
    return count > 0 ? `${count} 个变量` : "变量赋值";
  }
  const summary = getNodeSummary(body.type, body.data);
  return (
    summary.detail ||
    summary.outputs.join(" / ") ||
    summary.inputs.join(" / ") ||
    nodeTitles[body.type] ||
    body.type
  );
}

export default function WorkflowNode({
  id,
  data,
  type,
}: NodeProps<WorkflowNodeType>) {
  const runState =
    (data as WorkflowNodeData & { __workflowRuntime?: WorkflowNodeRunState })
      .__workflowRuntime ?? { status: "idle" };
  const actions = useContext(WorkflowNodeActionsContext);
  const loopBody = (
    data as WorkflowNodeData & {
      __loopBody?: {
        id: string;
        type: WorkflowNodeKind;
        data: WorkflowNodeData;
        runtime?: WorkflowNodeRunState;
      } | null;
      __loopBodyId?: string;
    }
  ).__loopBody;
  const loopBodyId =
    (data as WorkflowNodeData & { __loopBodyId?: string }).__loopBodyId ?? "";
  const loopBodySupported =
    loopBody !== null &&
    loopBody !== undefined &&
    LOOP_BODY_TYPES.some((item) => item.type === loopBody.type);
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
          {actions && !pinned && (
            <button
              type="button"
              className="workflow-node__delete nodrag nopan"
              aria-label="删除节点"
              title="删除节点"
              onPointerDown={(event) => event.stopPropagation()}
              onMouseDown={(event) => event.stopPropagation()}
              onClick={(event) => {
                event.stopPropagation();
                actions.onDelete(id);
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

      {type === "loop" && (
        <div className="workflow-loop-body nodrag nopan">
          <span className="workflow-loop-body__label">循环体</span>

          {loopBody && loopBodySupported ? (
            <button
              type="button"
              className={`workflow-loop-body__card workflow-loop-body__card--${
                loopBody.runtime?.status ?? "idle"
              }`}
              title="点击配置循环体节点"
              onPointerDown={(event) => event.stopPropagation()}
              onMouseDown={(event) => event.stopPropagation()}
              onClick={(event) => {
                event.stopPropagation();
                actions?.onSelectNode(loopBody.id);
              }}
            >
              <span className="workflow-loop-body__icon" aria-hidden="true">
                {getNodeIcon(loopBody.type, loopBody.data)}
              </span>
              <span className="workflow-loop-body__text">
                <strong>
                  {loopBody.data.label ?? nodeTitles[loopBody.type] ?? loopBody.type}
                </strong>
                <small>{bodySummaryText(loopBody)}</small>
              </span>
              <span className="workflow-loop-body__state">
                {statusLabels[loopBody.runtime?.status ?? "idle"]}
              </span>
            </button>
          ) : (
            <div className="workflow-loop-body__empty">
              <span>
                {loopBody
                  ? `不支持的循环体类型：${loopBody.type}`
                  : loopBodyId
                    ? `循环体节点不存在：${loopBodyId}`
                    : "尚未设置循环体"}
              </span>
            </div>
          )}

          <div className="workflow-loop-body__actions">
            <Dropdown
              trigger={["click"]}
              menu={{
                items: LOOP_BODY_TYPES.map((item) => ({
                  key: item.type,
                  label: item.label
                })),
                onClick: ({ key }) =>
                  actions?.onCreateLoopBody(id, key as WorkflowNodeKind)
              }}
            >
              <button
                type="button"
                className="workflow-loop-body__action"
                onPointerDown={(event) => event.stopPropagation()}
                onMouseDown={(event) => event.stopPropagation()}
                onClick={(event) => event.stopPropagation()}
              >
                {loopBody ? "更换循环体" : "+ 添加循环体节点"}
              </button>
            </Dropdown>

            {loopBody && (
              <button
                type="button"
                className="workflow-loop-body__action workflow-loop-body__action--danger"
                onPointerDown={(event) => event.stopPropagation()}
                onMouseDown={(event) => event.stopPropagation()}
                onClick={(event) => {
                  event.stopPropagation();
                  actions?.onRemoveLoopBody(id);
                }}
              >
                移除
              </button>
            )}
          </div>
        </div>
      )}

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
