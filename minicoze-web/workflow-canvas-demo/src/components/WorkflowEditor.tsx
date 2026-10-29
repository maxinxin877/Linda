import { useCallback, useState, type FormEvent } from 'react'
import {
  ReactFlow,
  Background,
  BackgroundVariant,
  Controls,
  MiniMap,
  addEdge,
  useNodesState,
  useEdgesState,
  type Connection,
  type NodeTypes,
} from '@xyflow/react'
import { serializeWorkflowDefinition } from '../utils/workflowSerializer'
import {
  buildWorkflowInputParams,
  getRunParameterConfigurationErrors,
} from '../utils/workflowRunParams'
import {
  formatRunResultValue,
  summarizeWorkflowRunResult,
} from '../utils/workflowRunResult'
import ErrorToast from './ErrorToast'
import WorkflowNode from './WorkflowNode'
import type {
  RunWorkflowPayload,
  WorkflowEdge,
  WorkflowNode as WorkflowNodeType,
  WorkflowNodeData,
  WorkflowNodeType as WorkflowNodeKind,
  WorkflowInputField,
  WorkflowOutputField,
  WorkflowRecord,
  WorkflowUpdatePayload,
} from '../types/workflow'
import '@xyflow/react/dist/style.css'
import '../styles/WorkflowEditor.css'

const nodeTitles: Record<WorkflowNodeKind, string> = {
  start: '开始',
  llm: '大模型',
  knowledge: '知识库',
  plugin: '插件',
  end: '结束',
}

type OutputFieldsEditorProps = {
  nodeId: string
  outputs: WorkflowOutputField[]
  showType?: boolean
  showValue?: boolean
  onChange: (outputs: WorkflowOutputField[]) => void
}

function OutputFieldsEditor({
  nodeId,
  outputs,
  showType = false,
  showValue = false,
  onChange,
}: OutputFieldsEditorProps) {
  const addOutput = () => {
    let number = 1
    let name = `output_${number}`

    while (outputs.some((output) => output.name === name)) {
      number += 1
      name = `output_${number}`
    }

    onChange([
      ...outputs,
      {
        name,
        ...(showType ? { type: 'string' } : {}),
        ...(showValue ? { value: '' } : {}),
      },
    ])
  }
  
  return (
    <>
      <button
        type="button"
        className="start-add-input-button"
        onClick={addOutput}
      >
        + 添加输出
      </button>

      {outputs.map((output, index) => (
        <div
          className="start-input-item"
          key={`${nodeId}-output-${index}`}
        >
          <label>输出名称</label>
          <input
            type="text"
            value={output.name}
            onChange={(event) => {
              const updatedOutputs = [...outputs]
              updatedOutputs[index] = {
                ...output,
                name: event.target.value,
              }
              onChange(updatedOutputs)
            }}
          />

          {showType && (
            <>
              <label>数据类型</label>
              <select
                value={output.type ?? 'string'}
                onChange={(event) => {
                  const updatedOutputs = [...outputs]
                  updatedOutputs[index] = {
                    ...output,
                    type: event.target.value,
                  }
                  onChange(updatedOutputs)
                }}
              >
                <option value="string">字符串（string）</option>
                <option value="number">数字（number）</option>
                <option value="boolean">布尔值（boolean）</option>
                <option value="object">对象（object）</option>
                <option value="array">数组（array）</option>
              </select>
            </>
          )}

          {showValue && (
            <>
              <label>输出值 / 变量引用</label>
              <textarea
                value={output.value ?? ''}
                placeholder="例如：{{plugin_node.output}}"
                onChange={(event) => {
                  const updatedOutputs = [...outputs]
                  updatedOutputs[index] = {
                    ...output,
                    value: event.target.value,
                  }
                  onChange(updatedOutputs)
                }}
              />
            </>
          )}

          <button
            type="button"
            className="start-delete-input-button"
            onClick={() => {
              onChange(outputs.filter((_, itemIndex) => itemIndex !== index))
            }}
          >
            删除输出
          </button>
        </div>
      ))}
    </>
  )
}

type WorkflowEditorProps = {
  workflow: WorkflowRecord
  onBack: () => void
  onSave: (payload: WorkflowUpdatePayload) => Promise<WorkflowRecord>
  onRun: (payload: RunWorkflowPayload) => Promise<unknown>
  onDelete: () => Promise<void>
}

function createSnapshot(
  name: string,
  description: string,
  status: string,
  definition: ReturnType<typeof serializeWorkflowDefinition>,
) {
  return JSON.stringify({
    name,
    description,
    status,
    definition,
  })
}

type RunParametersDialogProps = {
  inputs: WorkflowInputField[]
  running: boolean
  onCancel: () => void
  onSubmit: (inputParams: Record<string, unknown>) => void
}

function RunParametersDialog({
  inputs,
  running,
  onCancel,
  onSubmit,
}: RunParametersDialogProps) {
  const [values, setValues] = useState<Record<string, string>>(() =>
    Object.fromEntries(inputs.map((input) => [input.name, ''])),
  )
  const [validationError, setValidationError] = useState('')

  const configurationErrors = getRunParameterConfigurationErrors(inputs)

  const updateValue = (name: string, value: string) => {
    setValues((current) => ({ ...current, [name]: value }))
    setValidationError('')
  }

  const handleSubmit = (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault()

    if (running || configurationErrors.length > 0) {
      return
    }

    const result = buildWorkflowInputParams(inputs, values)

    if (!result.inputParams) {
      setValidationError(result.error ?? '运行参数校验失败')
      return
    }

    onSubmit(result.inputParams)
  }

  return (
    <div className="workflow-run-dialog-backdrop">
      <div
        className="workflow-run-dialog"
        role="dialog"
        aria-modal="true"
        aria-labelledby="run-parameters-title"
      >
        <div className="workflow-run-dialog__header">
          <div>
            <h2 id="run-parameters-title">填写运行参数</h2>
            <p>以下参数来自开始节点配置</p>
          </div>
          <button
            type="button"
            aria-label="关闭运行参数"
            onClick={onCancel}
            disabled={running}
          >
            <svg viewBox="0 0 24 24" aria-hidden="true">
              <path d="m7 7 10 10M17 7 7 17" />
            </svg>
          </button>
        </div>

        <form onSubmit={handleSubmit}>
          {inputs.length === 0 && (
            <p className="workflow-run-dialog__empty">
              当前开始节点没有运行参数，可以直接运行。
            </p>
          )}

          {inputs.map((input, index) => {
            const id = `run-parameter-${index}`
            const unsupported =
              input.type !== 'string' &&
              input.type !== 'number' &&
              input.type !== 'boolean'

            return (
              <div className="workflow-run-parameter" key={id}>
                <label htmlFor={id}>
                  <strong>{input.name || `参数 ${index + 1}`}</strong>
                  <span>
                    {input.type}
                    {input.required ? ' · 必填' : ' · 可选'}
                  </span>
                </label>

                {input.description && <p>{input.description}</p>}

                {input.type === 'string' && (
                  <input
                    id={id}
                    type="text"
                    value={values[input.name] ?? ''}
                    onChange={(event) =>
                      updateValue(input.name, event.target.value)
                    }
                    disabled={running}
                  />
                )}

                {input.type === 'number' && (
                  <input
                    id={id}
                    type="number"
                    step="any"
                    value={values[input.name] ?? ''}
                    onChange={(event) =>
                      updateValue(input.name, event.target.value)
                    }
                    disabled={running}
                  />
                )}

                {input.type === 'boolean' && (
                  <select
                    id={id}
                    value={values[input.name] ?? ''}
                    onChange={(event) =>
                      updateValue(input.name, event.target.value)
                    }
                    disabled={running}
                  >
                    <option value="">请选择</option>
                    <option value="true">true</option>
                    <option value="false">false</option>
                  </select>
                )}

                {unsupported && (
                  <p className="workflow-run-dialog__unsupported">
                    暂不支持该类型的运行输入，请联系工作流维护者或改用
                    string、number、boolean。
                  </p>
                )}
              </div>
            )
          })}

          {configurationErrors.length > 0 && (
            <p className="workflow-run-dialog__error" role="alert">
              {configurationErrors.join('；')}
            </p>
          )}

          {validationError && (
            <ErrorToast
              message={validationError}
              onDismiss={() => setValidationError('')}
            />
          )}

          <div className="workflow-run-dialog__actions">
            <button type="button" onClick={onCancel} disabled={running}>
              取消
            </button>
            <button
              type="submit"
              className="workflow-run-button"
              disabled={running || configurationErrors.length > 0}
            >
              {running ? '运行中…' : '确认运行'}
            </button>
          </div>
        </form>
      </div>
    </div>
  )
}

type RunResultState =
  | { status: 'running' }
  | { status: 'success'; data: unknown }
  | { status: 'error'; error: string }

type RunResultPanelProps = {
  result: RunResultState
  onClose: () => void
}

function RunResultPanel({ result, onClose }: RunResultPanelProps) {
  const successData = result.status === 'success' ? result.data : undefined
  const summary =
    result.status === 'success'
      ? summarizeWorkflowRunResult(successData)
      : null

  return (
    <aside className="workflow-run-result-panel" aria-live="polite">
      <div className="workflow-run-result-panel__header">
        <div>
          <h2>运行结果</h2>
          <span
            className={`workflow-run-result-panel__status workflow-run-result-panel__status--${result.status}`}
          >
            {result.status === 'running'
              ? '运行中'
              : result.status === 'success'
                ? '运行成功'
                : '运行失败'}
          </span>
        </div>
        <button
          type="button"
          aria-label="关闭运行结果"
          onClick={onClose}
        >
          <svg viewBox="0 0 24 24" aria-hidden="true">
            <path d="m7 7 10 10M17 7 7 17" />
          </svg>
        </button>
      </div>

      <div className="workflow-run-result-panel__body">
        {result.status === 'running' && (
          <div className="workflow-run-result-panel__loading">
            <span className="workflow-run-result-panel__spinner" />
            <p>正在执行工作流，请稍候…</p>
          </div>
        )}

        {result.status === 'error' && (
          <section className="workflow-run-result-panel__error">
            <h3>执行失败</h3>
            <pre>{result.error}</pre>
          </section>
        )}

        {summary && (
          <>
            <section className="workflow-run-result-section">
              <div className="workflow-run-result-section__title">
                <h3>最终输出</h3>
                {summary.primaryField && (
                  <span>{summary.primaryField}</span>
                )}
              </div>
              <pre>{formatRunResultValue(summary.primaryOutput)}</pre>
            </section>

            {summary.nodes.length > 0 && (
              <section className="workflow-run-result-section">
                <h3>节点执行详情</h3>
                <div className="workflow-run-node-results">
                  {summary.nodes.map((node, index) => (
                    <article key={`${node.id}-${index}`}>
                      <header>
                        <strong>{node.name || node.id}</strong>
                        {node.status && <span>{node.status}</span>}
                      </header>
                      {node.hasInput && (
                        <div>
                          <h4>输入</h4>
                          <pre>{formatRunResultValue(node.input)}</pre>
                        </div>
                      )}
                      {node.hasOutput && (
                        <div>
                          <h4>输出</h4>
                          <pre>{formatRunResultValue(node.output)}</pre>
                        </div>
                      )}
                      {node.error !== undefined && (
                        <div className="workflow-run-node-results__error">
                          <h4>错误</h4>
                          <pre>{formatRunResultValue(node.error)}</pre>
                        </div>
                      )}
                      {!node.hasInput &&
                        !node.hasOutput &&
                        node.error === undefined && (
                          <details>
                            <summary>节点原始数据</summary>
                            <pre>{formatRunResultValue(node.raw)}</pre>
                          </details>
                        )}
                    </article>
                  ))}
                </div>
              </section>
            )}

            {summary.logs !== undefined && (
              <section className="workflow-run-result-section">
                <h3>执行日志{summary.logsField ? ` · ${summary.logsField}` : ''}</h3>
                <pre>{formatRunResultValue(summary.logs)}</pre>
              </section>
            )}

            {summary.duration && (
              <p className="workflow-run-result-panel__duration">
                耗时字段 {summary.duration.field}：
                {formatRunResultValue(summary.duration.value)}
              </p>
            )}

            <details className="workflow-run-result-json">
              <summary>完整 JSON 响应</summary>
              <pre>{formatRunResultValue(successData)}</pre>
            </details>
          </>
        )}
      </div>
    </aside>
  )
}

function WorkflowEditor({
  workflow,
  onBack,
  onSave,
  onRun,
  onDelete,
}: WorkflowEditorProps) {
  const [isEditingName, setIsEditingName] = useState(false)

  // 控制缩略图显示
  const [showMiniMap, setShowMiniMap] = useState(false)

  // 控制添加节点菜单显示
  const [showNodeMenu, setShowNodeMenu] = useState(false)

  const [workflowName, setWorkflowName] = useState(workflow.name)
  const [nodes, setNodes, onNodesChange] =
    useNodesState<WorkflowNodeType>(workflow.definition.nodes)
  const [selectedNode, setSelectedNode] =
    useState<WorkflowNodeType | null>(null)
  const [edges, setEdges, onEdgesChange] =
    useEdgesState<WorkflowEdge>(workflow.definition.edges)
  const workflowDescription = workflow.description
  const workflowStatus = workflow.status ?? 'draft'
  const [savedSnapshot, setSavedSnapshot] = useState(() =>
    createSnapshot(
      workflow.name,
      workflow.description,
      workflowStatus,
      workflow.definition,
    ),
  )
  const [isSaving, setIsSaving] = useState(false)
  const [isRunning, setIsRunning] = useState(false)
  const [isDeleting, setIsDeleting] = useState(false)
  const [actionMessage, setActionMessage] = useState('')
  const [actionError, setActionError] = useState('')
  const [runDialogInputs, setRunDialogInputs] =
    useState<WorkflowInputField[] | null>(null)
  const [runResult, setRunResult] =
    useState<RunResultState | null>(null)
  const [runResultOpen, setRunResultOpen] = useState(false)
  const currentDefinition = serializeWorkflowDefinition(nodes, edges)
  const currentSnapshot = createSnapshot(
    workflowName,
    workflowDescription,
    workflowStatus,
    currentDefinition,
  )
  const isDirty = currentSnapshot !== savedSnapshot


// 更新节点数据
const updateNodeData = (
  nodeId: string,
  field: string,
  value: unknown,
) => {
  setNodes((currentNodes) =>
    currentNodes.map((node) =>
      node.id === nodeId
        ? {
            ...node,
            data: {
              ...node.data,
              [field]: value,
            } as WorkflowNodeData,
          }
        : node,
    ) as WorkflowNodeType[],
  )

  setSelectedNode((currentNode) =>
    currentNode && currentNode.id === nodeId
      ? ({
          ...currentNode,
          data: {
            ...currentNode.data,
            [field]: value,
          } as WorkflowNodeData,
        } as WorkflowNodeType)
      : currentNode,
  )
}
  const onConnect = useCallback(
    (connection: Connection) => {
      setEdges((currentEdges) =>
        addEdge(connection, currentEdges),
      )
    },
    [setEdges],
  )

  const handleSave = async () => {
    if (isSaving || isRunning || isDeleting) {
      return
    }

    const name = workflowName.trim()

    if (!name) {
      setActionError('工作流名称不能为空')
      return
    }

    const payload: WorkflowUpdatePayload = {
      name,
      description: workflowDescription,
      definition: currentDefinition,
      status: workflowStatus,
    }
    const savedAtStart = createSnapshot(
      name,
      workflowDescription,
      workflowStatus,
      payload.definition,
    )

    setWorkflowName(name)
    setIsSaving(true)
    setActionError('')
    setActionMessage('')

    try {
      await onSave(payload)
      setSavedSnapshot(savedAtStart)
      setActionMessage('保存成功')
    } catch (error) {
      setActionError(
        error instanceof Error ? error.message : '保存工作流失败',
      )
    } finally {
      setIsSaving(false)
    }
  }

  const handleOpenRunDialog = () => {
    if (isRunning || isSaving || isDeleting) {
      return
    }

    if (isDirty) {
      setActionError('请先保存当前修改后再运行工作流')
      return
    }

    const startNodes = nodes.filter((node) => node.type === 'start')

    if (startNodes.length === 0) {
      setActionError('未找到开始节点，无法运行工作流')
      return
    }

    if (startNodes.length > 1) {
      setActionError('当前运行仅支持一个开始节点')
      return
    }

    setActionError('')
    setActionMessage('')
    setRunResult(null)
    setRunResultOpen(false)
    setRunDialogInputs(startNodes[0].data.inputs)
  }

  const handleRunWorkflow = async (
    inputParams: Record<string, unknown>,
  ) => {
    if (isRunning || isSaving || isDeleting) {
      return
    }

    setIsRunning(true)
    setActionError('')
    setActionMessage('')
    setRunDialogInputs(null)
    setRunResult({ status: 'running' })
    setRunResultOpen(true)

    try {
      const result = await onRun({
        workflowId: workflow.workflowId,
        toolCallId: `call_${Date.now()}`,
        inputParams,
      })
      setRunResult({ status: 'success', data: result })
      setActionMessage('运行请求已完成')
    } catch (error) {
      setRunResult({
        status: 'error',
        error:
          error instanceof Error ? error.message : '运行工作流失败',
      })
    } finally {
      setIsRunning(false)
    }
  }

  const handleDelete = async () => {
    if (isDeleting || isSaving || isRunning) {
      return
    }

    if (!window.confirm(`确定删除工作流“${workflowName}”吗？`)) {
      return
    }

    setIsDeleting(true)
    setActionError('')
    setActionMessage('')

    try {
      await onDelete()
    } catch (error) {
      setActionError(
        error instanceof Error ? error.message : '删除工作流失败',
      )
      setIsDeleting(false)
    }
  }
  // 添加节点
  const addNode = (type: WorkflowNodeKind) => {
    const id = `node-${Date.now()}`

    const nodeConfig: Record<WorkflowNodeKind, WorkflowNodeData> = {
      start:{
        inputs: [],
      },
      llm:{
        model:'deepseek-v4-pro',
        systemPrompt:'',
        userPrompt:'',
        outputs:[
          {
            name:'output',
            type:'string',
          },
        ],
      },
      knowledge:{
        kbId:undefined,
        query:'',
        topK:5,
        minScore:0.5,
        inputs:[],
        outputs:[
          {
            name:'output',
            type:'string',
          },
        ],
      },
      plugin:{
        toolName:'',
        inputs:[],
        outputs:[
          {
            name:'output',
            type:'object'
          },
        ],
      },
      end:{
        outputs:[
          {
            name:'result',
            value:'',
          },
        ],
      }
    }
    const newNode = {
      id,
      type,
      position: {
        x: 150 + Math.random() * 300,
        y: 280 + Math.random() * 150,
      },
      data:nodeConfig[type],
    } as WorkflowNodeType

    setNodes((currentNodes) => [...currentNodes, newNode])
    setShowNodeMenu(false)
  }


  const nodeTypes: NodeTypes = {
    start: WorkflowNode,
    llm: WorkflowNode,
    knowledge: WorkflowNode,
    plugin: WorkflowNode,
    end: WorkflowNode,
  }

  return (
    <div className="workflow-editor">
      {/* 顶部 Header */}
      <header className="workflow-header">
        <div className="workflow-header__info">
            <button
              type="button"
              className="workflow-back-button"
              onClick={onBack}
              aria-label="返回工作流列表"
              title="返回工作流列表"
            >
              <svg viewBox="0 0 24 24" aria-hidden="true">
                <path d="M20 12H7M12 7l-5 5 5 5" />
              </svg>
            </button>

            {isEditingName ? (
              <input
                className="workflow-name-input"
                value={workflowName}
                onChange={(event) => setWorkflowName(event.target.value)}
                onKeyDown={(event) => {
                  if (event.key === 'Enter') {
                    setIsEditingName(false)
                  }
                  if (event.key === 'Escape') {
                    setIsEditingName(false)
                  }
                }}
                autoFocus
                aria-label="工作流名称"
              />
            ) : (
              <strong className="workflow-name-title">
                {workflowName || '未命名工作流'}
              </strong>
            )}

            <button
                type="button"
                className="workflow-name-edit-button"
                onClick={() => setIsEditingName((editing) => !editing)}
                aria-label={isEditingName ? '完成编辑' : '编辑工作流名称'}
                title={isEditingName ? '完成' : '编辑工作流名称'}
              >
                {isEditingName ? (
                  <span className="workflow-name-done-icon">
                    <svg viewBox="0 0 24 24" aria-hidden="true">
                      <path d="m5 12 4 4L19 6" />
                    </svg>
                  </span>
                ) : (
                  <svg
                    width="16"
                    height="16"
                    viewBox="0 0 24 24"
                    fill="none"
                    stroke="currentColor"
                    strokeWidth="1.8"
                    strokeLinecap="round"
                    strokeLinejoin="round"
                    aria-hidden="true"
                  >
                    <path d="M12 20h9" />
                    <path d="M16.5 3.5a2.12 2.12 0 0 1 3 3L8 18l-4 1 1-4Z" />
                  </svg>
                )}
              </button>

          </div>

        <div className="workflow-header-actions">
          <button
            type="button"
            className="workflow-run-button"
            onClick={handleOpenRunDialog}
            disabled={isRunning || isSaving || isDeleting}
          >
            <span className="workflow-run-button__icon">
              <svg viewBox="0 0 24 24" aria-hidden="true">
                <path d="m8 5 11 7-11 7V5Z" />
              </svg>
            </span>
            {isRunning ? '运行中…' : '运行'}
          </button>
          <button
            type="button"
            className="workflow-save-button"
            onClick={handleSave}
            disabled={!isDirty || isSaving || isRunning || isDeleting}
          >
            {isSaving ? '保存中…' : isDirty ? '保存' : '已保存'}
          </button>
          <button
            type="button"
            className="workflow-delete-button"
            onClick={handleDelete}
            disabled={isSaving || isRunning || isDeleting}
          >
            {isDeleting ? '删除中…' : '删除'}
          </button>
        </div>
      </header>

      {actionMessage && !actionError && (
        <div
          className="workflow-action-status workflow-action-status--success"
          role="status"
        >
          {actionMessage}
        </div>
      )}

      {actionError && (
        <ErrorToast
          message={actionError}
          onDismiss={() => setActionError('')}
        />
      )}

      {/* 主画布 */}
      <main className="workflow-canvas">
        <ReactFlow
          nodes={nodes}
          edges={edges}
          onNodesChange={onNodesChange}
          onEdgesChange={onEdgesChange}
          onConnect={onConnect}
          onNodeClick={(_, node) => {
            setSelectedNode(node as WorkflowNodeType)
          }}
          deleteKeyCode={['Backspace', 'Delete']}
          nodeTypes={nodeTypes}
          fitView
        >

          
          {/* 浅色网点背景 */}
          <Background
            variant={BackgroundVariant.Dots}
            gap={16}
            size={1}
            color="#dfe3dc"
          />

          {/* 画布控制器 */}
          <Controls />

          {/* 按钮控制缩略图 */}
          {showMiniMap && (
            <MiniMap
              pannable
              zoomable
            />
          )}
        </ReactFlow>

        {selectedNode && (
              <aside className="node-drawer">
                
                <div className="node-drawer__header">
                  <h3>
                    {selectedNode.data.label ?? nodeTitles[selectedNode.type]}
                  </h3>

                  <button
                    type="button"
                    aria-label="关闭节点配置"
                    title="关闭节点配置"
                    onClick={() => {
                      setSelectedNode(null)}}
                  >
                    <svg viewBox="0 0 24 24" aria-hidden="true">
                      <path d="m7 7 10 10M17 7 7 17" />
                    </svg>
                  </button>
                </div>

                <div className="node-drawer__content">
                {selectedNode.type === 'llm' && (
                  <>
                    <label>模型</label>
                    <input
                      type="text"
                      value={selectedNode.data.model ?? ''}
                      placeholder="请输入模型名称"
                      onChange={(event) =>
                        updateNodeData(
                          selectedNode.id,
                          'model',
                          event.target.value
                        )
                      }
                    />

                    <label>System Prompt</label>
                      <textarea
                          value={selectedNode.data.systemPrompt ?? ''}
                          placeholder="请输入 System Prompt"
                          onChange={(event) =>
                            updateNodeData(
                              selectedNode.id,
                              'systemPrompt',
                              event.target.value
                            )
                          }
                        />

                    <label>User Prompt</label>
                    <textarea
                      value={selectedNode.data.userPrompt ?? ''}
                      placeholder="请输入 User Prompt"
                      onChange={(event) =>
                        updateNodeData(
                          selectedNode.id,
                          'userPrompt',
                          event.target.value
                        )
                      }
                    />

                    <h4>输出定义</h4>
                    <OutputFieldsEditor
                      nodeId={selectedNode.id}
                      outputs={selectedNode.data.outputs}
                      showType
                      onChange={(outputs) =>
                        updateNodeData(
                          selectedNode.id,
                          'outputs',
                          outputs,
                        )
                      }
                    />
                  </>
                )}

                {selectedNode.type === 'knowledge' && (
                <>
                  <label>知识库 ID</label>
                    <input
                      type="number"
                      value={selectedNode.data.kbId ?? ''}
                      placeholder="请输入知识库 ID"
                      onChange={(event) =>
                        updateNodeData(
                          selectedNode.id,
                          'kbId',
                          event.target.value === ''
                            ? undefined
                            : Number(event.target.value)
                        )
                      }
                    />

                    <label>检索问题</label>
                    <textarea
                      value={selectedNode.data.query ?? ''}
                      placeholder="请输入检索问题，可使用变量引用"
                      onChange={(event) =>
                        updateNodeData(
                          selectedNode.id,
                          'query',
                          event.target.value
                        )
                      }
                    />

                    <label>返回结果数量（Top K）</label>
                    <input
                      type="number"
                      min={1}
                      value={selectedNode.data.topK ?? ''}
                      onChange={(event) =>
                        updateNodeData(
                          selectedNode.id,
                          'topK',
                          event.target.value===''?undefined:Number(event.target.value)
                        )
                      }
                    />

                    <label>最低相似度（Min Score）</label>
                    <input
                      type="number"
                      min={0}
                      max={1}
                      step={0.1}
                      value={selectedNode.data.minScore ?? 0.5}
                      onChange={(event) =>
                        updateNodeData(
                          selectedNode.id,
                          'minScore',
                          Number(event.target.value)
                        )
                      }
                    />
                  </>
                )}

                
                {selectedNode.type === 'plugin' && (
                  <>
                    <h4>插件配置</h4>

                    <label>插件工具名称</label>
                    <input
                      type="text"
                      value={selectedNode.data.toolName ?? ''}
                      placeholder="例如：weather__get_weather"
                      onChange={(event) =>
                        updateNodeData(
                          selectedNode.id,
                          'toolName',
                          event.target.value
                        )
                      }
                    />

                    <h4>输入参数</h4>

                    <button
                      type="button"
                      className="start-add-input-button"
                      onClick={() => {
                        const inputs = selectedNode.data.inputs ?? []

                        let number = 1
                        let newName = `param_${number}`

                        while (inputs.some((input) => input.name === newName)) {
                          number++
                          newName = `param_${number}`
                        }

                        updateNodeData(
                          selectedNode.id,
                          'inputs',
                          [...inputs, { name: newName, value: '' }]
                        )
                      }}
                    >
                      + 添加输入参数
                    </button>

                    {(selectedNode.data.inputs ?? []).map((input, index, inputs) => (
                      <div className="start-input-item" key={`${selectedNode.id}-plugin-input-${index}`}>
                        <label>参数名称</label>
                        <input
                          type="text"
                          value={input.name}
                          onChange={(event) => {
                            const updatedInputs = [...inputs]
                            updatedInputs[index] = {
                              ...input,
                              name: event.target.value,
                            }
                            updateNodeData(
                              selectedNode.id,
                              'inputs',
                              updatedInputs
                            )
                          }}
                        />

                        <label>参数值 / 变量引用</label>
                        <textarea
                          value={input.value ?? ''}
                          placeholder="例如：{{node_1.city}}"
                          onChange={(event) => {
                            const updatedInputs = [...inputs]
                            updatedInputs[index] = {
                              ...input,
                              value: event.target.value,
                            }
                            updateNodeData(
                              selectedNode.id,
                              'inputs',
                              updatedInputs
                            )
                          }}
                        />

                        <button
                          type="button"
                          className="start-delete-input-button"
                          onClick={() => {
                            updateNodeData(
                              selectedNode.id,
                              'inputs',
                              inputs.filter((_, i) => i !== index)
                            )
                          }}
                        >
                          删除参数
                        </button>
                      </div>
                    ))}

                    <h4>输出定义</h4>
                    <OutputFieldsEditor
                      nodeId={selectedNode.id}
                      outputs={selectedNode.data.outputs}
                      showType
                      onChange={(outputs) =>
                        updateNodeData(
                          selectedNode.id,
                          'outputs',
                          outputs,
                        )
                      }
                    />
                  </>
                )}


                
                {selectedNode.type === 'end' && (
                  <>
                    <h4>输出参数</h4>
                    <OutputFieldsEditor
                      nodeId={selectedNode.id}
                      outputs={selectedNode.data.outputs}
                      showValue
                      onChange={(outputs) =>
                        updateNodeData(
                          selectedNode.id,
                          'outputs',
                          outputs,
                        )
                      }
                    />
                  </>
                )}

                
                {selectedNode.type === 'start' && (
                  <>
                    <h4>输入参数</h4>
                    
                  <button
                   className="start-add-input-button"
                    type="button"
                    onClick={() => {
                      const currentInputs = Array.isArray(selectedNode.data.inputs)
                        ? selectedNode.data.inputs
                        : []

                      // 找到尚未使用的参数名称
                      let number = 1
                      let newName = `input_${number}`

                      while (currentInputs.some((input) => input.name === newName)) {
                        number++
                        newName = `input_${number}`
                      }

                      const newInput = {
                        name: newName,
                        type: 'string',
                        required: false,
                        description: '',
                      }

                      updateNodeData(
                        selectedNode.id,
                        'inputs',
                        [...currentInputs, newInput]
                      )
                    }}
                  >
                    + 添加输入参数
                  </button>


                    {(() => {
                      const inputItems = []
                      const inputs = Array.isArray(selectedNode.data.inputs)
                        ? selectedNode.data.inputs
                        : []

                      for (let index = 0; index < inputs.length; index++) {
                        const input = inputs[index]

                        inputItems.push(
                          <div className="start-input-item" key={index}>
                            <label>参数名称</label>
                            <input
                              type="text"
                              value={input.name ?? ''}
                              onChange={(event) => {
                                const updatedInputs = [...inputs]
                                updatedInputs[index] = {
                                  ...input,
                                  name: event.target.value,
                                }
                                updateNodeData(
                                  selectedNode.id,
                                  'inputs',
                                  updatedInputs
                                )
                              }}
                            />

                            <label>数据类型</label>
                            <select
                              value={input.type ?? 'string'}
                              onChange={(event) => {
                                const updatedInputs = [...inputs]
                                updatedInputs[index] = {
                                  ...input,
                                  type: event.target.value,
                                }
                                updateNodeData(
                                  selectedNode.id,
                                  'inputs',
                                  updatedInputs
                                )
                              }}
                            >
                              <option value="string">字符串（string）</option>
                              <option value="number">数字（number）</option>
                              <option value="boolean">布尔值（boolean）</option>
                              <option value="file">文件（file）</option>
                            </select>

                            <label>是否必填</label>
                            <input
                              type="checkbox"
                              checked={input.required ?? false}
                              onChange={(event) => {
                                const updatedInputs = [...inputs]
                                updatedInputs[index] = {
                                  ...input,
                                  required: event.target.checked,
                                }
                                updateNodeData(
                                  selectedNode.id,
                                  'inputs',
                                  updatedInputs
                                )
                              }}
                            />

                            <label>参数说明</label>
                            <textarea
                              value={input.description ?? ''}
                              placeholder="请输入参数说明"
                              onChange={(event) => {
                                const updatedInputs = [...inputs]
                                updatedInputs[index] = {
                                  ...input,
                                  description: event.target.value,
                                }
                                updateNodeData(
                                  selectedNode.id,
                                  'inputs',
                                  updatedInputs
                                )
                              }}
                            />

                                                        
                            <button
                              className="start-delete-input-button"
                              type="button"
                              onClick={() => {
                                const currentInputs = Array.isArray(selectedNode.data.inputs)
                                  ? selectedNode.data.inputs
                                  : []

                                const updatedInputs = currentInputs.filter(
                                  (_, i) => i !== index
                                )

                                updateNodeData(
                                  selectedNode.id,
                                  'inputs',
                                  updatedInputs
                                )
                              }}
                            >
                              删除参数
                            </button>

                          </div>
                        )
                      }

                      return inputItems
                    })()}
                  </>
                )}

              </div>

              
              </aside>
            )}

        {/* 底部工具栏 */}
        <div className="workflow-toolbar">
          {/* 添加节点菜单：默认隐藏 */}
          {showNodeMenu && (
            <div className="workflow-node-menu">
              <button
                className="workflow-node-menu__item"
                onClick={() => addNode('start')}
              >
                <span className="node-menu-icon">S</span>
                <span>开始节点</span>
              </button>

              <button
                className="workflow-node-menu__item"
                onClick={() => addNode('llm')}
              >
                <span className="node-menu-icon">L</span>
                <span>LLM节点</span>
              </button>

              <button
                className="workflow-node-menu__item"
                onClick={() => addNode('knowledge')}
              >
                <span className="node-menu-icon">K</span>
                <span>知识库节点</span>
              </button>

              <button
                className="workflow-node-menu__item"
                onClick={() => addNode('plugin')}
              >
                <span className="node-menu-icon">P</span>
                <span>插件节点</span>
              </button>

              <button
                className="workflow-node-menu__item"
                onClick={() => addNode('end')}
              >
                <span className="node-menu-icon">E</span>
                <span>结束节点</span>
              </button>
            </div>
          )}

          {/* 添加节点按钮：始终显示 */}
          <button
            className="workflow-toolbar__button workflow-toolbar__button--primary"
            onClick={() =>
              setShowNodeMenu((prev) => !prev)
            }
          >
            <svg
              className="toolbar-plus"
              viewBox="0 0 24 24"
              aria-hidden="true"
            >
              <path d="M12 5v14M5 12h14" />
            </svg>
            添加节点
          </button>

          {/* 缩略图按钮：始终显示 */}
          <button
            className={`workflow-toolbar__button ${
              showMiniMap
                ? 'workflow-toolbar__button--active'
                : ''
            }`}
            onClick={() =>
              setShowMiniMap((prev) => !prev)
            }
          >
            <svg
              className="toolbar-thumbnail-icon"
              viewBox="0 0 24 24"
              aria-hidden="true"
            >
              <rect x="4" y="4" width="6" height="6" rx="1" />
              <rect x="14" y="4" width="6" height="6" rx="1" />
              <rect x="4" y="14" width="6" height="6" rx="1" />
              <rect x="14" y="14" width="6" height="6" rx="1" />
            </svg>
            缩略图
          </button>
        </div>
      </main>

      {runDialogInputs && (
        <RunParametersDialog
          inputs={runDialogInputs}
          running={isRunning}
          onCancel={() => {
            if (!isRunning) {
              setRunDialogInputs(null)
            }
          }}
          onSubmit={handleRunWorkflow}
        />
      )}

      {runResultOpen && runResult && (
        <RunResultPanel
          result={runResult}
          onClose={() => setRunResultOpen(false)}
        />
      )}
    </div>
  )
}

export default WorkflowEditor
