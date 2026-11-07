import { Handle, Position, type NodeProps } from "@xyflow/react";
import type {
  WorkflowNode as WorkflowNodeType,
  WorkflowNodeType as WorkflowNodeKind,
} from "../../types/workflow";

const nodeTitles: Record<WorkflowNodeKind, string> = {
  start: "开始",
  llm: "大模型",
  knowledge: "知识库",
  plugin: "插件",
  end: "结束",
};

export default function WorkflowNode({
  data,
  type,
}: NodeProps<WorkflowNodeType>) {
  return (
    <div className="workflow-node">
      <Handle type="target" position={Position.Left} />

      <div className="workflow-node__title">
        {data.label ?? nodeTitles[type]}
      </div>

      <Handle type="source" position={Position.Right} />
    </div>
  );
}
