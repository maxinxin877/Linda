
import type {
  WorkflowEdge,
  WorkflowNode,
} from '../types/workflow'
import {
  serializeWorkflow,
  deserializeWorkflow,
  generateWorkflowCode,
} from './workflowSerializer'

const STORAGE_KEY = 'minicoze-workflow'

/**
 * 本地工作流数据结构
 */
export interface StoredWorkflow {
  name: string
  code: string
  description: string
  nodes: WorkflowNode[]
  edges: WorkflowEdge[]
}

/**
 * 保存工作流到本地
 */
export function saveWorkflow(
  nodes: WorkflowNode[],
  edges: WorkflowEdge[],
  workflowName: string,
  workflowCode: string,
  workflowDescription: string,
): void {
  const json = serializeWorkflow(
    nodes,
    edges,
    workflowName,
    workflowCode,
    workflowDescription,
  )

  localStorage.setItem(STORAGE_KEY, json)
}

/**
 * 从本地读取工作流
 */
export function loadWorkflow(): StoredWorkflow | null {
  const json = localStorage.getItem(STORAGE_KEY)

  if (!json) {
    return null
  }

  try {
    const workflow = deserializeWorkflow(json)

    return {
      name: workflow.name,
      code: workflow.code,
      description: workflow.description,
      nodes: workflow.definition.nodes,
      edges: workflow.definition.edges,
    }
  } catch (error) {
    console.error('读取本地工作流失败：', error)
    return null
  }
}

/**
 * 获取初始化工作流
 */
export function getInitialWorkflow(
  initialNodes: WorkflowNode[],
  initialEdges: WorkflowEdge[],
): StoredWorkflow {
  const savedWorkflow = loadWorkflow()

  if (savedWorkflow) {
    return savedWorkflow
  }

  return {
    name: '画布测试',
    code: generateWorkflowCode(),
    description: '',
    nodes: initialNodes,
    edges: initialEdges,
  }
}
