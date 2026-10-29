import { useEffect, useState } from 'react'
import {
  deleteWorkflow,
  getWorkflow,
  runWorkflow,
  updateWorkflow,
} from '../api/workflow'
import ErrorToast from '../components/ErrorToast'
import WorkflowEditor from '../components/WorkflowEditor'
import type { WorkflowRecord } from '../types/workflow'
import '../styles/WorkflowListPage.css'

type WorkflowEditorPageProps = {
  workflowId: string
  onBack: () => void
}

export default function WorkflowEditorPage({
  workflowId,
  onBack,
}: WorkflowEditorPageProps) {
  const [workflow, setWorkflow] = useState<WorkflowRecord | null>(null)
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState('')
  const [reloadKey, setReloadKey] = useState(0)

  useEffect(() => {
    let active = true

    setLoading(true)
    setError('')
    setWorkflow(null)

    getWorkflow(workflowId)
      .then((record) => {
        if (active) {
          setWorkflow(record)
        }
      })
      .catch((requestError: unknown) => {
        if (active) {
          setError(
            requestError instanceof Error
              ? requestError.message
              : '工作流加载失败',
          )
        }
      })
      .finally(() => {
        if (active) {
          setLoading(false)
        }
      })

    return () => {
      active = false
    }
  }, [workflowId, reloadKey])

  if (loading) {
    return (
      <div className="workflow-page-state">
        <p>正在加载工作流…</p>
      </div>
    )
  }

  if (error || !workflow) {
    return (
      <div className="workflow-page-state workflow-page-state--error">
        <h1>无法打开工作流</h1>
        <p>请返回工作流列表后重试，或重新加载当前工作流。</p>
        <div>
          <button type="button" onClick={onBack}>
            返回工作流列表
          </button>
          <button
            type="button"
            onClick={() => setReloadKey((key) => key + 1)}
          >
            重新加载
          </button>
        </div>
        <ErrorToast message={error || '工作流不存在'} />
      </div>
    )
  }

  return (
    <WorkflowEditor
      key={workflow.workflowId}
      workflow={workflow}
      onBack={onBack}
      onSave={(payload) => updateWorkflow(workflow.workflowId, payload)}
      onRun={runWorkflow}
      onDelete={async () => {
        await deleteWorkflow(workflow.workflowId)
        onBack()
      }}
    />
  )
}
