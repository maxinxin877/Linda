// minicoze-web/src/api/agentEval.ts
//
// 核心 D《68 · 测评管理接口文档》§4 那 16 个接口的封装，一个不多一个不少。
// 这一层唯一知道 URL；不 try/catch、不弹提示 —— 业务码非 0 已经由 utils/request.ts 的
// unwrap 抛成 ApiError 并弹过一次 toast 了。
//
// baseURL 已经是 /api，所以这里从 /v1/eval 写起，再拼一层 /api 会变成 /api/api/v1/eval。
// /v1/eval 属 JWT 域（文档 §3.1）：4xxxx 走 HTTP 200 + body.code，与插件评测那套 /eval 无关。
//
// USE_AGENT_EVAL_MOCK：后端 maxinxin 的 16 个接口已在 commit 8a0062b 全部实现并跑通迁移，
// 所以默认走真实接口。保留这个开关只为了本地没起后端时能切回假数据演示；
// 两边的函数签名逐一对应，切换时页面与组件代码一行都不用动。
import { http, type RequestConfig } from '../utils/request';
import { mockAgentEval } from './agentEvalMock';
import type {
  CreateDatasetItemsRequest,
  CreateDatasetRequest,
  DatasetDetailVO,
  DatasetItemVO,
  DatasetItemQuery,
  DatasetQuery,
  DatasetVO,
  EvalPage,
  EvaluatorDetailVO,
  EvaluatorQuery,
  EvaluatorRequest,
  EvaluatorVO,
  ExperimentDetailVO,
  ExperimentQuery,
  ExperimentReportVO,
  ExperimentVO,
  StartExperimentRequest,
  StartExperimentResult,
  UpdateDatasetRequest,
  UpdateEvaluatorRequest
} from '../types/agentEval';

export const USE_AGENT_EVAL_MOCK = false;

const BASE = '/v1/eval';

// ---------------------------------------------------------------- 评测集（7 个）

/** 创建评测集：POST /v1/eval/datasets。名称 ≤64 字符，超出与空名都是 40000 */
export function createDataset(body: CreateDatasetRequest): Promise<DatasetVO> {
  if (USE_AGENT_EVAL_MOCK) return mockAgentEval.createDataset(body);
  return http.post<DatasetVO>(`${BASE}/datasets`, body);
}

/** 评测集列表：GET /v1/eval/datasets。keyword 按名称模糊，page 从 1 起 */
export function listDatasets(query: DatasetQuery = {}, config?: RequestConfig): Promise<EvalPage<DatasetVO>> {
  if (USE_AGENT_EVAL_MOCK) return mockAgentEval.listDatasets(query);
  return http.get<EvalPage<DatasetVO>>(`${BASE}/datasets`, { params: query, ...config });
}

/**
 * 评测集详情：GET /v1/eval/datasets/{id}
 *
 * 后端条目分页：itemPage 从 1 起，itemPageSize 默认 100、上限 200。
 * VO 里 itemTotal 是总数、items 只是当前页，别把 items.length 当总数渲染。
 */
export function getDataset(datasetId: string, query: DatasetItemQuery = {}, config?: RequestConfig): Promise<DatasetDetailVO> {
  if (USE_AGENT_EVAL_MOCK) return mockAgentEval.getDataset(datasetId);
  return http.get<DatasetDetailVO>(`${BASE}/datasets/${datasetId}`, { params: query, ...config });
}

/** 改评测集：PATCH /v1/eval/datasets/{id}。PATCH 语义，不传的字段保持原值。后端返回 Result<Void>，data 为 null */
export function updateDataset(datasetId: string, body: UpdateDatasetRequest): Promise<void> {
  if (USE_AGENT_EVAL_MOCK) return mockAgentEval.updateDataset(datasetId, body).then(() => undefined);
  return http.patch<void>(`${BASE}/datasets/${datasetId}`, body);
}

/**
 * 删评测集：DELETE /v1/eval/datasets/{id}
 *
 * 级联删该集下所有条目，但**不影响已完成的实验** —— 实验里存的是数据快照（文档 5.5）。
 * 破坏性操作，调用方必须二次确认，并把条目数写进确认文案。
 */
export function deleteDataset(datasetId: string): Promise<void> {
  if (USE_AGENT_EVAL_MOCK) return mockAgentEval.deleteDataset(datasetId);
  return http.delete<void>(`${BASE}/datasets/${datasetId}`);
}

/** 批量新增条目：POST /v1/eval/datasets/{id}/items。单次上限 50 条，超出 40000 */
export function createDatasetItems(datasetId: string, body: CreateDatasetItemsRequest): Promise<DatasetItemVO[]> {
  if (USE_AGENT_EVAL_MOCK) return mockAgentEval.createDatasetItems(datasetId, body);
  return http.post<DatasetItemVO[]>(`${BASE}/datasets/${datasetId}/items`, body);
}

/** 删条目：DELETE /v1/eval/datasets/{id}/items/{itemId} */
export function deleteDatasetItem(datasetId: string, itemId: string): Promise<void> {
  if (USE_AGENT_EVAL_MOCK) return mockAgentEval.deleteDatasetItem(datasetId, itemId);
  return http.delete<void>(`${BASE}/datasets/${datasetId}/items/${itemId}`);
}

// ---------------------------------------------------------------- 评估器（5 个）

/**
 * 创建评估器：POST /v1/eval/evaluators
 *
 * config 的结构由 type 决定，两者对不上后端直接 40000。代码评估器要求 code 里
 * 必须定义 evaluate(input_text, expected_output, actual_output)，缺这个函数是参数错误、
 * 不是执行失败，建的时候就拦下来。
 */
export function createEvaluator(body: EvaluatorRequest): Promise<EvaluatorVO> {
  if (USE_AGENT_EVAL_MOCK) return mockAgentEval.createEvaluator(body);
  return http.post<EvaluatorVO>(`${BASE}/evaluators`, body);
}

/** 评估器列表：GET /v1/eval/evaluators。列表不含 config，正文要详情才有 */
export function listEvaluators(query: EvaluatorQuery = {}, config?: RequestConfig): Promise<EvalPage<EvaluatorVO>> {
  if (USE_AGENT_EVAL_MOCK) return mockAgentEval.listEvaluators(query);
  return http.get<EvalPage<EvaluatorVO>>(`${BASE}/evaluators`, { params: query, ...config });
}

/** 评估器详情：GET /v1/eval/evaluators/{id}，比列表多一个 config 全文 */
export function getEvaluator(evaluatorId: string, config?: RequestConfig): Promise<EvaluatorDetailVO> {
  if (USE_AGENT_EVAL_MOCK) return mockAgentEval.getEvaluator(evaluatorId);
  return http.get<EvaluatorDetailVO>(`${BASE}/evaluators/${evaluatorId}`, config);
}

/**
 * 改评估器：PATCH /v1/eval/evaluators/{id}
 *
 * 改动只影响之后的实验，已完成实验的报告读的是当时快照。
 * 后端返回 Result<Void>，data 为 null，调用方不要拿返回值当 VO 用。
 */
export function updateEvaluator(evaluatorId: string, body: UpdateEvaluatorRequest): Promise<void> {
  if (USE_AGENT_EVAL_MOCK) return mockAgentEval.updateEvaluator(evaluatorId, body).then(() => undefined);
  return http.patch<void>(`${BASE}/evaluators/${evaluatorId}`, body);
}

/**
 * 删评估器：DELETE /v1/eval/evaluators/{id}
 *
 * 已被实验引用的评估器本期**允许删除**（文档 5.12），删完历史报告里的评估器名靠快照撑着。
 * 所以删除前必须提示一句，不能默默删。
 */
export function deleteEvaluator(evaluatorId: string): Promise<void> {
  if (USE_AGENT_EVAL_MOCK) return mockAgentEval.deleteEvaluator(evaluatorId);
  return http.delete<void>(`${BASE}/evaluators/${evaluatorId}`);
}

// ---------------------------------------------------------------- 实验（4 个）

/**
 * 发起实验：POST /v1/eval/experiments —— 评测集 + 智能体 + 评估器三元组
 *
 * 三条前置：agentId 必须属于当前用户且**已发布**（否则 40400，所以选择器只列已发布的）、
 * evaluatorIds 至少一个、评测集有条目。返回体只有 id 和 queued，进度靠轮询。
 */
export function startExperiment(body: StartExperimentRequest): Promise<StartExperimentResult> {
  if (USE_AGENT_EVAL_MOCK) return mockAgentEval.startExperiment(body);
  return http.post<StartExperimentResult>(`${BASE}/experiments`, body);
}

/** 实验列表：GET /v1/eval/experiments。只支持按 datasetId / agentId 过滤，没有关键词也没有状态 */
export function listExperiments(query: ExperimentQuery = {}, config?: RequestConfig): Promise<EvalPage<ExperimentVO>> {
  if (USE_AGENT_EVAL_MOCK) return mockAgentEval.listExperiments(query);
  return http.get<EvalPage<ExperimentVO>>(`${BASE}/experiments`, { params: query, ...config });
}

/**
 * 实验详情：GET /v1/eval/experiments/{id}，比列表多 items（逐条得分）
 *
 * 轮询就轮询这一个，建议 2 秒；running 期间 items 会一条条长出来。
 * 轮询请配 silent：刚提交那一瞬可能查不到，弹 toast 只会吓人。
 */
export function getExperiment(experimentId: string, config?: RequestConfig): Promise<ExperimentDetailVO> {
  if (USE_AGENT_EVAL_MOCK) return mockAgentEval.getExperiment(experimentId);
  return http.get<ExperimentDetailVO>(`${BASE}/experiments/${experimentId}`, { ...config });
}

/** 实验报告：GET /v1/eval/experiments/{id}/report。与详情同源，但按「问题优先」重排 */
export function getExperimentReport(experimentId: string, config?: RequestConfig): Promise<ExperimentReportVO> {
  if (USE_AGENT_EVAL_MOCK) return mockAgentEval.getExperimentReport(experimentId);
  return http.get<ExperimentReportVO>(`${BASE}/experiments/${experimentId}/report`, config);
}
