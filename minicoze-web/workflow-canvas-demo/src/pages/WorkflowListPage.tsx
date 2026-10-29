import { useEffect, useState, type FormEvent } from 'react'
import { createWorkflow, listWorkflows } from '../api/workflow'
import ErrorToast from '../components/ErrorToast'
import type {
  WorkflowDefinition,
  WorkflowNodeType,
  WorkflowSummary,
} from '../types/workflow'
import {
  createDefaultWorkflowDefinition,
  generateWorkflowCode,
} from '../utils/workflowSerializer'
import '../styles/WorkflowListPage.css'

type WorkflowListPageProps = {
  onOpenWorkflow: (workflowId: string) => void
}

const nodeLabels: Record<WorkflowNodeType, string> = {
  start: '开始',
  llm: '大模型',
  knowledge: '知识库',
  plugin: '插件',
  end: '结束',
}

function getNodeStats(definition?: WorkflowDefinition) {
  if (!definition) {
    return []
  }

  const counts = definition.nodes.reduce<Partial<Record<WorkflowNodeType, number>>>(
    (current, node) => ({
      ...current,
      [node.type]: (current[node.type] ?? 0) + 1,
    }),
    {},
  )

  return (Object.keys(counts) as WorkflowNodeType[]).map((type) => ({
    type,
    label: nodeLabels[type],
    count: counts[type] ?? 0,
  }))
}

export default function WorkflowListPage({
  onOpenWorkflow,
}: WorkflowListPageProps) {
  const [workflows, setWorkflows] = useState<WorkflowSummary[]>([])
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState('')
  const [reloadKey, setReloadKey] = useState(0)
  const [createOpen, setCreateOpen] = useState(false)
  const [name, setName] = useState('')
  const [description, setDescription] = useState('')
  const [creating, setCreating] = useState(false)
  const [createError, setCreateError] = useState('')

  useEffect(() => {
    let active = true

    setLoading(true)
    setError('')

    listWorkflows()
      .then((data) => {
        if (active) {
          setWorkflows(data.list)
        }
      })
      .catch((requestError: unknown) => {
        if (active) {
          setError(
            requestError instanceof Error
              ? requestError.message
              : '工作流列表加载失败',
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
  }, [reloadKey])

  const closeCreateDialog = () => {
    if (creating) {
      return
    }

    setCreateOpen(false)
    setCreateError('')
  }

  const handleCreate = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault()

    if (creating) {
      return
    }

    const normalizedName = name.trim()

    if (!normalizedName) {
      setCreateError('请输入工作流名称')
      return
    }

    setCreating(true)
    setCreateError('')

    try {
      const workflow = await createWorkflow({
        name: normalizedName,
        code: generateWorkflowCode(),
        description: description.trim(),
        definition: createDefaultWorkflowDefinition(),
      })

      setCreating(false)
      onOpenWorkflow(workflow.workflowId)
    } catch (requestError) {
      setCreateError(
        requestError instanceof Error
          ? requestError.message
          : '创建工作流失败',
      )
      setCreating(false)
    }
  }

  return (
    <div className="workflow-list-page">
      <header className="workflow-list-nav">
        <span className="workflow-list-nav__mark">M</span>
        <span className="workflow-list-nav__product">MiniCoze</span>
        <span className="workflow-list-nav__section">工作流</span>
      </header>

      <main className="workflow-list-main">
        <div className="workflow-list-heading">
          <div>
            <h1>工作流</h1>
            <p>
              用可视化画布把检索、模型、代码与条件判断编排成可复用的任务流
            </p>
          </div>
          <button
            type="button"
            className="workflow-create-button"
            onClick={() => setCreateOpen(true)}
          >
            <svg viewBox="0 0 24 24" aria-hidden="true">
              <path d="M12 5v14M5 12h14" />
            </svg>
            创建工作流
          </button>
        </div>

        {loading && (
          <p
            className="workflow-list-state workflow-list-state--loading"
            role="status"
          >
            正在加载工作流…
          </p>
        )}

        {!loading && error && (
          <div className="workflow-list-state workflow-list-state--error">
            <p>工作流列表暂时无法加载</p>
            <button type="button" onClick={() => setReloadKey((key) => key + 1)}>
              重新加载
            </button>
          </div>
        )}

        {!loading && !error && workflows.length === 0 && (
          <p className="workflow-list-state">暂无工作流，请先创建一个。</p>
        )}

        {!loading && !error && workflows.length > 0 && (
          <div className="workflow-card-list">
            {workflows.map((workflow) => {
              const stats = getNodeStats(workflow.definition)

              return (
                <button
                  type="button"
                  className="workflow-card"
                  key={workflow.workflowId}
                  onClick={() => onOpenWorkflow(workflow.workflowId)}
                >
                  <span className="workflow-card__icon" aria-hidden="true">
                    <svg viewBox="0 0 24 24">
                      <rect x="4" y="4" width="6" height="6" rx="1.5" />
                      <rect x="14" y="14" width="6" height="6" rx="1.5" />
                      <path d="M10 7h4a3 3 0 0 1 3 3v4" />
                    </svg>
                  </span>
                  <span className="workflow-card__content">
                    <strong>{workflow.name}</strong>
                    <span className="workflow-card__description">
                      {workflow.description || '暂无描述'}
                    </span>
                    {stats.length > 0 && (
                      <span className="workflow-card__stats">
                        {stats.map((stat) => (
                          <span key={stat.type}>
                            {stat.label} ×{stat.count}
                          </span>
                        ))}
                      </span>
                    )}
                  </span>
                  <span className="workflow-card__arrow" aria-hidden="true">
                    <svg viewBox="0 0 24 24">
                      <path d="M5 12h14M14 7l5 5-5 5" />
                    </svg>
                  </span>
                </button>
              )
            })}
          </div>
        )}
      </main>

      {createOpen && (
        <div className="workflow-dialog-backdrop">
          <div
            className="workflow-dialog"
            role="dialog"
            aria-modal="true"
            aria-labelledby="create-workflow-title"
          >
            <div className="workflow-dialog__header">
              <h2 id="create-workflow-title">创建工作流</h2>
              <button
                type="button"
                aria-label="关闭"
                onClick={closeCreateDialog}
                disabled={creating}
              >
                <svg viewBox="0 0 24 24" aria-hidden="true">
                  <path d="m7 7 10 10M17 7 7 17" />
                </svg>
              </button>
            </div>

            <form onSubmit={handleCreate}>
              <label htmlFor="workflow-name">工作流名称</label>
              <input
                id="workflow-name"
                value={name}
                onChange={(event) => setName(event.target.value)}
                placeholder="请输入工作流名称"
                autoFocus
              />

              <label htmlFor="workflow-description">工作流描述</label>
              <textarea
                id="workflow-description"
                value={description}
                onChange={(event) => setDescription(event.target.value)}
                placeholder="可选"
              />

              <div className="workflow-dialog__actions">
                <button
                  type="button"
                  onClick={closeCreateDialog}
                  disabled={creating}
                >
                  取消
                </button>
                <button
                  type="submit"
                  className="workflow-create-button"
                  disabled={creating}
                >
                  {creating ? '创建中…' : '创建'}
                </button>
              </div>
            </form>
          </div>
        </div>
      )}

      {error && !createOpen && <ErrorToast message={error} />}
      {createOpen && createError && (
        <ErrorToast
          message={createError}
          onDismiss={() => setCreateError('')}
        />
      )}
    </div>
  )
}
