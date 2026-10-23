import { useCallback, useState } from 'react'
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
import {
  serializeWorkflow,
  deserializeWorkflow,
} from '../utils/workflowSerializer'
import { getInitialWorkflow } from '../utils/workflowStorage'
import {
  getWorkflow,
  runWorkflow,
  saveWorkflow as saveWorkflowToBackend,
  updateWorkflow,
} from '../api/workflow'
import WorkflowNode from './WorkflowNode'
import type {
  WorkflowEdge,
  WorkflowNode as WorkflowNodeType,
  WorkflowNodeData,
  WorkflowNodeType as WorkflowNodeKind,
  WorkflowOutputField,
} from '../types/workflow'
import '@xyflow/react/dist/style.css'
import '../styles/WorkflowEditor.css'

// 初始节点
const initialNodes: WorkflowNodeType[] = [
  {
    id: 'node_1',
    type: 'start',
    position: { x: 100, y: 200 },
    data: {
      inputs: [
        {
          name: 'input',
          type: 'string',
          required: true,
          description: '用户输入',
        },
      ],
    },
  },
  {
    id: 'node_2',
    type: 'llm',
    position: { x: 350, y: 200 },
    data: {
      model: 'deepseek-v4-pro',
      systemPrompt: '你是旅游规划师',
      userPrompt: '请规划：{{node_1.input}}',
      outputs: [
        {
          name: 'output',
          type: 'string',
        },
      ],
    },
  },
  {
    id: 'node_3',
    type: 'end',
    position: { x: 600, y: 200 },
    data: {
      outputs: [
        {
          name: 'result',
          value: '{{node_2.output}}',
        },
      ],
    },
  },
]

 // 初始连线
const initialEdges: WorkflowEdge[] = [
  {
    id: 'edge_1',
    source: 'node_1',
    target: 'node_2',
  },
  {
    id: 'edge_2',
    source: 'node_2',
    target: 'node_3',
  },
]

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

function WorkflowEditor() {
  const [isEditingName, setIsEditingName] = useState(false)

  // 控制缩略图显示
  const [showMiniMap, setShowMiniMap] = useState(false)

  // 控制添加节点菜单显示
  const [showNodeMenu, setShowNodeMenu] = useState(false)

  // 统一初始化工作流：优先读取本地保存的数据
  const [initialWorkflow] = useState(() =>
    getInitialWorkflow(initialNodes, initialEdges),
  )

  // 工作流名称
  const [workflowName, setWorkflowName] = useState(
    initialWorkflow.name,
  )

  // 工作流编码
  const [workflowCode, setWorkflowCode] = useState(
    initialWorkflow.code,
  )

  // 工作流描述
  const [workflowDescription, setWorkflowDescription] = useState(
    initialWorkflow.description,
  )

  // 节点状态
  const [nodes, setNodes, onNodesChange] =
    useNodesState<WorkflowNodeType>(initialWorkflow.nodes)

  // 选中节点状态
  const [selectedNode, setSelectedNode] =
    useState<WorkflowNodeType | null>(null)

  // 连线状态
  const [edges, setEdges, onEdgesChange] =
    useEdgesState<WorkflowEdge>(initialWorkflow.edges)

    const [workflowId, setWorkflowId] = useState<string | null>(null)
    
    // 运行当前画布中的工作流
// 运行当前工作流
// 运行当前工作流
const handleRunWorkflow = async () => {
  if (!workflowId) {
    alert('请先点击“保存到后端”，保存成功后再运行工作流。')
    return
  }

  try {
    console.log('开始运行工作流，ID：', workflowId)

    const result = await runWorkflow({
      workflowId,
      toolCallId: `call_${Date.now()}`,
      inputParams: {
        text: '这是一段测试文本，用来测试大模型总结。',
      },
    })

    console.log('工作流运行响应：', result)
    alert('已收到后端运行接口响应，请检查控制台中的结果。')
  } catch (error) {
    console.error('工作流运行失败：', error)

    alert(
      `运行失败：${
        error instanceof Error ? error.message : '未知错误'
      }`,
    )
  }
}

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
    // 将当前画布保存到后端
// 将当前画布保存到后端

const handleSaveToBackend = async () => {
  try {
    const payload = {
      name: workflowName,
      code: workflowCode,
      description: workflowDescription,
      definition: { nodes, edges },
    }

    // 有 ID：更新已有工作流；没有 ID：创建新工作流
    const result = workflowId
      ? await updateWorkflow(workflowId, payload)
      : await saveWorkflowToBackend(payload)

    // 始终记录本次成功保存的工作流 ID
    setWorkflowId(result.workflowId)

    alert(
      workflowId
        ? '工作流更新成功！'
        : `工作流创建成功！ID：${result.workflowId}`,
    )
  } catch (error) {
    console.error('保存工作流失败：', error)
    alert(
      error instanceof Error
        ? error.message
        : '保存工作流失败，请稍后重试',
    )
  }
}

// 从后端加载指定的工作流
const handleLoadRemoteWorkflow = async () => {
  // 如果已经保存或加载过工作流，优先使用对应 ID
  const targetWorkflowId = workflowId ?? '2113554429458354177'

  try {
    const workflow = await getWorkflow(targetWorkflowId)

    setNodes(workflow.definition.nodes as WorkflowNodeType[])
    setEdges(workflow.definition.edges as WorkflowEdge[])

    setWorkflowName(workflow.name)
    setWorkflowCode(workflow.code)
    setWorkflowDescription(workflow.description)
    setWorkflowId(workflow.workflowId)
    setSelectedNode(null)

    console.log('加载的工作流：', workflow)
    alert('后端工作流加载成功！')
  } catch (error) {
    console.error('加载工作流失败：', error)

    alert(
      `加载失败：${
        error instanceof Error ? error.message : '未知错误'
      }`,
    )
  }
}

  // 创建连线
  const onConnect = useCallback(
    (connection: Connection) => {
      setEdges((currentEdges) =>
        addEdge(connection, currentEdges),
      )
    },
    [setEdges],
  )
// 导出当前工作流为 JSON 文件
const handleExportWorkflow = () => {
  const json = serializeWorkflow(
    nodes,
    edges,
    workflowName,
    workflowCode,
    workflowDescription,
  )

  const blob = new Blob([json], {
    type: 'application/json',
  })

  const url = URL.createObjectURL(blob)
  const link = document.createElement('a')

  link.href = url
  link.download = 'workflow.json'
  link.click()

  URL.revokeObjectURL(url)
}

// 从 JSON 文件导入工作流
const handleImportWorkflow = (
  event: React.ChangeEvent<HTMLInputElement>,
) => {
  const file = event.target.files?.[0]

  if (!file) return

  const reader = new FileReader()

  reader.onload = () => {
    try {
      const json = String(reader.result)
      const workflow = deserializeWorkflow(json)

      setNodes(workflow.definition.nodes)
      setEdges(workflow.definition.edges)
      setWorkflowName(workflow.name)
      setWorkflowCode(workflow.code)
      setWorkflowDescription(workflow.description)
      setSelectedNode(null)

      alert('工作流导入成功')
    } catch (error) {
      const message =
        error instanceof Error
          ? error.message
          : '未知错误'

      alert(`导入失败：${message}`)
    } finally {
      // 允许再次选择同一个文件
      event.target.value = ''
    }
  }

  reader.onerror = () => {
    alert('文件读取失败')
    event.target.value = ''
  }

  reader.readAsText(file)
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
                  <span className="workflow-name-done-icon">✓</span>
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
            className="workflow-run-button"
            onClick={handleRunWorkflow}
          >
            <span className="workflow-run-button__icon"></span>
            运行工作流
          </button>
        </div>

          <div className="workflow-file-actions">
            <button
              type="button"
              onClick={handleExportWorkflow}
            >
              导出 JSON
            </button>

            <label className="workflow-import-label">
              导入 JSON
              <input
                type="file"
                accept=".json,application/json"
                onChange={handleImportWorkflow}
                hidden
              />
            </label>

            <button
              type="button"
              onClick={handleSaveToBackend}
            >
              保存到后端
            </button>

            <button
              type="button"
              onClick={handleLoadRemoteWorkflow}
            >
              从后端加载
            </button>
          </div>
      </header>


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
                    onClick={() => {
                      setSelectedNode(null)}}
                  >
                    ×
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
            <span className="toolbar-plus">＋</span>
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
            <span className="toolbar-thumbnail-icon">▦</span>
            缩略图
          </button>
        </div>
      </main>
    </div>
  )
}

export default WorkflowEditor
