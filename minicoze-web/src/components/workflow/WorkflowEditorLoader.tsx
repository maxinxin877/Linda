import { useEffect, useState } from "react";
import { Button } from "antd";
import {
  deleteWorkflow,
  getWorkflow,
  runWorkflow,
  updateWorkflow,
} from "../../api/workflow";
import ErrorState from "../status/ErrorState";
import LoadingState from "../status/LoadingState";
import WorkflowEditor from "./WorkflowEditor";
import type { WorkflowRecord } from "../../types/workflow";
import "../../styles/workflow/list.css";

type WorkflowEditorLoaderProps = {
  workflowId: string;
  onBack: () => void;
};

export default function WorkflowEditorLoader({
  workflowId,
  onBack,
}: WorkflowEditorLoaderProps) {
  const [workflow, setWorkflow] = useState<WorkflowRecord | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState("");
  const [reloadKey, setReloadKey] = useState(0);

  useEffect(() => {
    let active = true;

    setLoading(true);
    setError("");
    setWorkflow(null);

    getWorkflow(workflowId)
      .then((record) => {
        if (active) {
          setWorkflow(record);
        }
      })
      .catch((requestError: unknown) => {
        if (active) {
          setError(
            requestError instanceof Error
              ? requestError.message
              : "工作流加载失败",
          );
        }
      })
      .finally(() => {
        if (active) {
          setLoading(false);
        }
      });

    return () => {
      active = false;
    };
  }, [workflowId, reloadKey]);

  if (loading) {
    return (
      <div className="workflow-page-state">
        <LoadingState mode="page" />
      </div>
    );
  }

  if (error || !workflow) {
    return (
      <div className="workflow-page-state workflow-page-state--error">
        <ErrorState
          title="无法打开工作流"
          description={error || "工作流不存在"}
          onRetry={() => setReloadKey((key) => key + 1)}
        />
        <Button onClick={onBack}>返回工作流列表</Button>
      </div>
    );
  }

  return (
    <WorkflowEditor
      key={workflow.workflowId}
      workflow={workflow}
      onBack={onBack}
      onSave={(payload) => updateWorkflow(workflow.workflowId, payload)}
      onRun={runWorkflow}
      onDelete={async () => {
        await deleteWorkflow(workflow.workflowId);
        onBack();
      }}
    />
  );
}
