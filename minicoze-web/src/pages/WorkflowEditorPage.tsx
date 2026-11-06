import { useNavigate, useParams } from "react-router-dom";
import WorkflowEditorLoader from "../components/workflow/WorkflowEditorLoader";
import "../styles/workflow/list.css";

export default function WorkflowEditorPage() {
  const { workflowId } = useParams<{ workflowId: string }>();
  const navigate = useNavigate();

  if (!workflowId) {
    return <div className="workflow-page-state">缺少工作流 ID</div>;
  }

  return (
    <WorkflowEditorLoader
      workflowId={workflowId}
      onBack={() => navigate("/app/workflow")}
    />
  );
}
