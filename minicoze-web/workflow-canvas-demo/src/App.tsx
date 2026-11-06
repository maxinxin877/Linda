import WorkflowEditorLoader from "../../src/components/workflow/WorkflowEditorLoader";
import WorkflowList from "../../src/components/workflow/WorkflowList";
import { useWorkflowRoute } from "./router";

function App() {
  const { route, navigate } = useWorkflowRoute();

  if (route.page === "editor") {
    return (
      <WorkflowEditorLoader
        workflowId={route.workflowId}
        onBack={() => navigate("/workflows")}
      />
    );
  }

  return (
    <WorkflowList
      standalone
      onOpenWorkflow={(workflowId) =>
        navigate(`/workflows/${encodeURIComponent(workflowId)}`)
      }
    />
  );
}

export default App;
