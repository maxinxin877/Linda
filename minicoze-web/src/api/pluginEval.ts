// minicoze-web/src/api/pluginEval.ts
//
// 插件评测的接口层。和 api/plugin.ts 同一套规矩：这一层唯一知道 URL，不 try/catch、不弹提示，
// 业务码非 0 已经由 utils/request.ts 的 unwrap 抛成 ApiError 并弹过一次 toast 了。
//
// 路径以 /eval 起头：baseURL 已经是 /api，后端 @RequestMapping("/eval")，
// 再写一层 /api 会变成 /api/api/eval。
//
// 数据集、用例、批次三组接口是工作流评测共用的（后端 EvalController 就一个类），
// 所以只有「建数据集」和「发起跑批」分插件/工作流两条路径，其余全部共用。
// 这一期界面只走插件那两条，共用接口里的 datasetId 一定来自 targetType='plugin' 的数据集。
import { http, type RequestConfig } from '../utils/request';
import type {
  CreateEvalCaseRequest,
  CreatePluginDatasetRequest,
  EvalCase,
  EvalCaseResult,
  EvalDataset,
  EvalListData,
  EvalRun,
  StartEvalRunOptions
} from '../types/pluginEval';

/**
 * 建插件评测集：POST /eval/plugin/datasets
 *
 * 后端会先 pluginService.getPluginDetail(pluginId) 借一遍归属校验
 * （EvalServiceImpl:137-139），不是自己的插件在这里就被挡掉，返回 40400/40300。
 * toolCode 只校验非空，**不校验该插件下真有这个工具** —— 工具名写错要到跑批那一步
 * 才炸（invokeTool 查不到工具 → success=false + 「该插件下工具不存在」）。
 * 所以界面这里必须用下拉选工具，不能让人手填字符串。
 */
export function createPluginDataset(data: CreatePluginDatasetRequest): Promise<EvalDataset> {
  return http.post<EvalDataset>('/eval/plugin/datasets', data);
}

/**
 * 插件评测集列表：GET /eval/plugin/datasets
 *
 * 后端固定按 createdBy + targetType='plugin' 过滤、按 createdAt 倒序，**没有分页也没有关键词**，
 * total 就是 list.size()。要按插件筛选就传 pluginId（可选）。
 * 静默调用（silent）：详情页后台刷新列表时不希望失败弹一条 toast 打断操作，自己渲染错误态。
 */
export function listPluginDatasets(pluginId?: string, config?: RequestConfig): Promise<EvalListData<EvalDataset>> {
  return http.get<EvalListData<EvalDataset>>('/eval/plugin/datasets', {
    params: pluginId ? { pluginId } : undefined,
    ...config
  });
}

/**
 * 删数据集：DELETE /eval/datasets/{datasetId}
 *
 * 软删（写 deleted_at）。挂在 /eval/datasets 而不是 /eval/plugin/datasets 下，
 * 因为工作流评测共用这一条。历史 eval_run 还挂着它，所以不给物理删。
 */
export function deleteDataset(datasetId: string): Promise<void> {
  return http.delete<void>(`/eval/datasets/${datasetId}`);
}

/** 用例列表：GET /eval/datasets/{datasetId}/cases，同样没有分页，全量返回 */
export function listCases(datasetId: string, config?: RequestConfig): Promise<EvalListData<EvalCase>> {
  return http.get<EvalListData<EvalCase>>(`/eval/datasets/${datasetId}/cases`, config);
}

/**
 * 建用例：POST /eval/datasets/{datasetId}/cases
 *
 * 后端校验（EvalServiceImpl:591-606）：name 非空、input 必须是 JSON 对象、
 * expect 必须是**非空**对象 —— 一条断言都没配的用例直接 40000，
 * 因为「没断言就算通过」正是评测里最坏的假绿。enabled 由后端写死 true。
 */
export function createCase(datasetId: string, data: CreateEvalCaseRequest): Promise<EvalCase> {
  return http.post<EvalCase>(`/eval/datasets/${datasetId}/cases`, data);
}

/**
 * 删用例：DELETE /eval/datasets/{datasetId}/cases/{caseId}
 *
 * **物理删**（和数据集的软删不一样，用例没有 deleted_at 列）。
 * 已跑过的批次不受影响：eval_case_result 冗余存了 case_name，删了用例结果照样读得出名字。
 */
export function deleteCase(datasetId: string, caseId: string): Promise<void> {
  return http.delete<void>(`/eval/datasets/${datasetId}/cases/${caseId}`);
}

/**
 * 发起插件跑批：POST /eval/plugin/datasets/{datasetId}/runs
 *
 * 立即返回一条 status='running' 的批次，执行体扔线程池（EvalServiceImpl:338）。
 * 三条要提前让界面知道的后果：
 * - 每条用例都是一次**真实工具调用**，会往 plugin_invocation 里写流水；
 * - 用例为空（或全没启用）→ 40000「该数据集没有启用的用例」，不会建出空批次；
 * - 返回体里的 passed/failed/skipped 全是 0，汇总只在批次结束时回写。
 * 没有中止接口，唯一能踩的刹车是这里的 maxFailures。
 */
export function startPluginRun(datasetId: string, options?: StartEvalRunOptions): Promise<EvalRun> {
  return http.post<EvalRun>(`/eval/plugin/datasets/${datasetId}/runs`, options ?? {});
}

/**
 * 批次进度：GET /eval/runs/{evalRunId}
 *
 * 归属靠 requireDataset 校验（不是自己的数据集 → 40300，数据集已删 → 40400）。
 * 轮询请配 silent：批次刚提交的那一瞬可能查不到，弹 toast 只会吓人。
 */
export function getRun(evalRunId: string, config?: RequestConfig): Promise<EvalRun> {
  return http.get<EvalRun>(`/eval/runs/${evalRunId}`, config);
}

/**
 * 逐条结果：GET /eval/runs/{evalRunId}/results
 *
 * 按结果行 id 升序 = 按用例执行顺序。**running 期间就会返回已跑完的那几条**，
 * 所以进度条的分子数这里拿，不用等批次结束。
 * 后端存了每条的实际 output 和 traceId，但没放进 EvalCaseResultVO：
 * 界面想看「实际返回了什么」只有 scores[].detail 里那段截到 200 字的预览。
 */
export function listResults(evalRunId: string, config?: RequestConfig): Promise<EvalListData<EvalCaseResult>> {
  return http.get<EvalListData<EvalCaseResult>>(`/eval/runs/${evalRunId}/results`, config);
}
