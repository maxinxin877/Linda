import { http, type RequestConfig } from '../utils/request';

/**
 * 链路追踪接口层。
 *
 * 只有四个接口，全部在后端 TraceController 下：
 * - GET /traces                 列表（当前用户，按开始时间倒序，limit 上限 100）
 * - GET /traces/{traceId}       链路汇总
 * - GET /traces/{traceId}/plugins        插件工具调用明细
 * - GET /traces/{traceId}/retrievals     知识库检索明细
 * - GET /traces/{traceId}/workflow-runs  工作流运行明细（含节点）
 *
 * 字段名与后端 VO 一一对应，不做重命名：改名会让"接口文档和代码对不上"，
 * 排查时还得回头翻这一层。id 类字段后端已序列化成字符串（防 JS 精度丢失）。
 */

export type TraceStatus = 'RUNNING' | 'SUCCEEDED' | 'FAILED' | 'ABORTED' | 'TIMEOUT';

export type TraceSource = 'WEB_UI' | 'SDK_API';

/** 一条链路的汇总（对应后端 TraceVO） */
export interface TraceItem {
  traceId: string;
  conversationId: string | null;
  agentId: string | null;
  userId: string | null;
  /** 工具/工作流内部再发起的链路会挂在父链路上，顶层对话为 null */
  parentTraceId: string | null;
  traceSource: TraceSource | string;
  status: TraceStatus | string;
  inputText: string | null;
  modelName: string | null;
  promptTokens: number | null;
  completionTokens: number | null;
  totalTokens: number | null;
  llmCallCount: number | null;
  toolCallCount: number | null;
  /** 工具失败次数。与 toolCallCount 分开：后者只表示调用了几次，全失败时同样 > 0 */
  toolFailedCount: number | null;
  referenceCount: number | null;
  /**
   * 思考 token 数（推理模型的 reasoning_tokens）。
   * 与 completionTokens 分开记：推理模型把思考也算进输出预算，
   * 「正文没出来但 completion 满了」只有拆开才看得懂。
   */
  reasoningTokens: number | null;
  /**
   * 结束原因：stop / length / tool_limit 等。
   * length 表示被 max_tokens 截断，正文可能不完整甚至为空。
   * 历史数据为 null（当时未记录）。
   */
  finishReason: string | null;
  /**
   * 首 token 耗时（整数毫秒）；未产出 token 时为 null。
   *
   * 语义是「第一个正文 token」，**不含思维链**。推理模型思考数秒才出正文时
   * 这里会显示很大的值，但用户其实早就在看思考过程了。
   * 判断「用户多久看到反应」请看 firstReasoningMs。
   */
  firstTokenMs: number | null;
  /**
   * 首响应耗时（整数毫秒）：第一个任意 token（含思维链）。
   *
   * 这是用户真正感知到的「屏幕开始有反应」。非推理模型下与 firstTokenMs 相等；
   * 历史数据为 null（该指标 2026-11-18 才加）。
   */
  firstReasoningMs: number | null;
  /** prepare 阶段耗时（整数毫秒）：请求线程内落库 + 持行锁的时间，在首字指标之前 */
  prepareCostMs: number | null;
  /** 上下文压缩耗时（整数毫秒）；0 表示未触发压缩，null 表示历史数据未测量 */
  compressCostMs: number | null;
  /** 总耗时（整数毫秒）；RUNNING 时为 null */
  durationMs: number | null;
  errorCode: string | null;
  errorMessage: string | null;
  startedAt: string;
  finishedAt: string | null;
}

export interface TraceListQuery {
  status?: string;
  conversationId?: string;
  agentId?: string;
  /** 默认 20，后端上限 100 */
  limit?: number;
  offset?: number;
}

/** 一次插件工具调用（对应后端 PluginInvocationVO） */
export interface TracePluginInvocation {
  id: string;
  pluginId: string | null;
  pluginName: string | null;
  toolCode: string;
  status: string;
  toolCallId: string | null;
  messageId: string | null;
  args: unknown;
  output: unknown;
  error: string | null;
  durationMs: number | null;
  startedAt: string | null;
  finishedAt: string | null;
}

/** 一次知识库检索（对应后端 RetrieveTraceVO）；returnedCount 为 0 是正常未命中 */
export interface TraceRetrieval {
  id: string;
  traceId: string;
  queryText: string | null;
  kbIds: string[];
  hitChunkIds: string[];
  topK: number | null;
  minScore: number | null;
  returnedCount: number | null;
  top1Score: number | null;
  latencyMs: number | null;
  createdAt: string | null;
}

/** 工作流单个节点（对应后端 WorkflowRunNodeVO） */
export interface TraceWorkflowNode {
  id: string;
  nodeId: string | null;
  nodeType: string | null;
  status: string | null;
  durationMs: number | null;
  input: unknown;
  output: unknown;
  errorMessage: string | null;
  startedAt: string | null;
  endedAt: string | null;
}

/** 一次工作流运行（对应后端 WorkflowRunVO） */
export interface TraceWorkflowRun {
  id: string;
  workflowId: string | null;
  workflowName: string | null;
  status: string | null;
  toolCallId: string | null;
  messageId: string | null;
  input: unknown;
  output: unknown;
  errorMessage: string | null;
  /** 由后端用起止时间现算，未结束时为 null */
  durationMs: number | null;
  startedAt: string | null;
  endedAt: string | null;
  nodes: TraceWorkflowNode[];
}

/** 日趋势的一个点 */
export interface TraceStatsDailyPoint {
  /** yyyy-MM-dd */
  day: string;
  /** 计数类字段同样是字符串（后端 Long 全局序列化为 string） */
  count: string;
  failed: string;
}

/**
 * 工作台运行统计（对应后端 WorkbenchStatsVO）。
 *
 * 🔴 计数与耗时全部是**字符串**：后端把 Long 统一序列化成 string 防 JS 精度丢失。
 * 读的时候必须过 Number()，直接参与算术会得到 "41" + 1 = "411" 这种结果。
 */
export interface TraceStats {
  days: number;
  totalCount: string;
  succeededCount: string;
  failedCount: string;
  abortedCount: string;
  runningCount: string;
  /** 0-100 的整数；窗口内无已结束链路时为 null */
  successRate: number | null;
  totalTokens: string;
  avgTokens: string | null;
  avgFirstTokenMs: string | null;
  avgDurationMs: string | null;
  p50DurationMs: string | null;
  p95DurationMs: string | null;
  daily: TraceStatsDailyPoint[];
}

/** 链路列表；参数 undefined 时 axios 不会带上该 query */
export function getTraces(query: TraceListQuery = {}, config: RequestConfig = {}) {
  return http.get<TraceItem[]>('/traces', { ...config, params: query });
}

/**
 * 运行统计；按时间窗口真正切分，不是"取最近 N 条"。
 *
 * @param days 统计窗口天数，后端夹紧到 1..90
 */
export function getTraceStats(days = 7, config: RequestConfig = {}) {
  return http.get<TraceStats>('/traces/stats', { ...config, params: { days } });
}

/** 链路汇总；不属于当前用户与不存在同返 40400 */
export function getTrace(traceId: string, config: RequestConfig = {}) {
  return http.get<TraceItem>(`/traces/${traceId}`, config);
}

/** 该链路的插件调用明细；未调用插件时返回空数组 */
export function getTracePluginInvocations(traceId: string, config: RequestConfig = {}) {
  return http.get<TracePluginInvocation[]>(`/traces/${traceId}/plugins`, config);
}

/** 该链路的知识库检索明细；未触发检索时返回空数组 */
export function getTraceRetrievals(traceId: string, config: RequestConfig = {}) {
  return http.get<TraceRetrieval[]>(`/traces/${traceId}/retrievals`, config);
}

/** 该链路的工作流运行明细（含节点）；未调用工作流时返回空数组 */
export function getTraceWorkflowRuns(traceId: string, config: RequestConfig = {}) {
  return http.get<TraceWorkflowRun[]>(`/traces/${traceId}/workflow-runs`, config);
}