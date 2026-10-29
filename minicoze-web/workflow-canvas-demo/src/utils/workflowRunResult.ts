export type WorkflowRunNodeResult = {
  id: string
  name?: string
  status?: string
  hasInput: boolean
  input?: unknown
  hasOutput: boolean
  output?: unknown
  error?: unknown
  raw: unknown
}

export type WorkflowRunResultView = {
  primaryOutput: unknown
  primaryField?: string
  nodes: WorkflowRunNodeResult[]
  logs?: unknown
  logsField?: string
  duration?: {
    field: string
    value: unknown
  }
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value)
}

function findField(
  record: Record<string, unknown>,
  keys: string[],
): { key: string; value: unknown } | undefined {
  for (const key of keys) {
    if (Object.prototype.hasOwnProperty.call(record, key)) {
      return { key, value: record[key] }
    }
  }

  return undefined
}

export function summarizeWorkflowRunResult(
  data: unknown,
): WorkflowRunResultView {
  if (!isRecord(data)) {
    return {
      primaryOutput: data,
      nodes: [],
    }
  }

  const primary = findField(data, [
    'output',
    'result',
    'finalOutput',
    'finalResult',
    'answer',
  ])
  const nodeField = findField(data, [
    'nodeResults',
    'nodeExecutions',
    'executions',
    'nodeStatuses',
  ])
  const logField = findField(data, [
    'logs',
    'executionLogs',
    'log',
  ])
  const duration = findField(data, [
    'durationMs',
    'elapsedMs',
    'duration',
    'executionTime',
  ])

  const nodes = Array.isArray(nodeField?.value)
    ? nodeField.value.map((item, index): WorkflowRunNodeResult => {
        if (!isRecord(item)) {
          return {
            id: `node-${index + 1}`,
            hasInput: false,
            hasOutput: false,
            raw: item,
          }
        }

        const id = findField(item, ['nodeId', 'id'])
        const name = findField(item, ['name'])
        const status = findField(item, ['status'])
        const input = findField(item, ['input', 'inputs'])
        const output = findField(item, ['output', 'outputs', 'result'])
        const error = findField(item, ['error', 'errorMessage'])

        return {
          id:
            id === undefined
              ? `node-${index + 1}`
              : String(id.value),
          name:
            name === undefined ? undefined : String(name.value),
          status:
            status === undefined ? undefined : String(status.value),
          hasInput: input !== undefined,
          input: input?.value,
          hasOutput: output !== undefined,
          output: output?.value,
          error: error?.value,
          raw: item,
        }
      })
    : []

  return {
    primaryOutput: primary?.value ?? data,
    primaryField: primary?.key,
    nodes,
    logs: logField?.value,
    logsField: logField?.key,
    ...(duration === undefined
      ? {}
      : { duration: { field: duration.key, value: duration.value } }),
  }
}

export function formatRunResultValue(value: unknown): string {
  if (typeof value === 'string') {
    return value
  }

  if (value === undefined) {
    return 'undefined'
  }

  try {
    return JSON.stringify(value, null, 2)
  } catch {
    return String(value)
  }
}
