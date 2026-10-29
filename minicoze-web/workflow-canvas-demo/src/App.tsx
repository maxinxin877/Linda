
import WorkflowEditorPage from './pages/WorkflowEditorPage'
import WorkflowListPage from './pages/WorkflowListPage'
import { useWorkflowRoute } from './router'

function App() {
  const { route, navigate } = useWorkflowRoute()

  if (route.page === 'editor') {
    return (
      <WorkflowEditorPage
        workflowId={route.workflowId}
        onBack={() => navigate('/workflows')}
      />
    )
  }

  return (
    <WorkflowListPage
      onOpenWorkflow={(workflowId) =>
        navigate(`/workflows/${encodeURIComponent(workflowId)}`)
      }
    />
  )
}

export default App
