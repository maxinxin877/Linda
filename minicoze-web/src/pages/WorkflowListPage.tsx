import { useNavigate } from "react-router-dom";
import WorkflowList from "../components/workflow/WorkflowList";

export default function WorkflowListPage() {
  const navigate = useNavigate();

  return (
    <WorkflowList
      onOpenWorkflow={(workflowId) =>
        navigate(`/app/workflow/${encodeURIComponent(workflowId)}`)
      }
    />
  );
}
