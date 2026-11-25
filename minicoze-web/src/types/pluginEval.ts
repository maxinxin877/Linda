// minicoze-web/src/types/pluginEval.ts
//
// 逐字对齐后端 com.minicoze.server.workflow 包里的评测契约（vo/Eval*VO、dto/*RequestDTO、
// service/eval/EvalScorer）。这一期界面只跑 targetType='plugin'，但数据集/用例/批次三组
// 接口是工作流评测共用的，所以类型里保留 workflow 分支，不是我为将来预留。
//
// 三条来自后端事实的写法约束：
// - application.yml 配了 jackson.default-property-inclusion: always，可空字段一定会出现在
//   JSON 里（值可能是 null），所以一律 `| null` 而不是 `?:`。
// - 所有 id 是 19 位雪花，后端 VO 已经用 String.valueOf 转成字符串。写 number 会在比较时
//   静默失效（超过 2^53），也禁止 Number() 转换。
// - 时间字段是 LocalDateTime，Spring Boot 输出 ISO-8601 无时区后缀，如 "2026-11-22T15:41:38"。
import type { ToolArgs } from './plugin';

/** 评测目标。后端常量见 EvalServiceImpl:67-68 */
export type EvalTargetType = 'workflow' | 'plugin';

/**
 * 批次状态与用例状态共用这一组字符串（后端 EvalServiceImpl:62-65 的四个常量）。
 *
 * 注意批次终态的口径：passed+failed==0 才算 failed，只要跑出过结果就是 success
 * （EvalServiceImpl:452）。所以「批次 success + 通过率 0%」是合法组合，
 * 界面不能拿 status 当「这批用例都过了」来渲染。
 */
export type EvalStatus = 'running' | 'success' | 'failed' | 'skipped';

/** 列表接口的 data。后端没有分页插件，total 就是 list.size()，没有 page/pageSize */
export interface EvalListData<T> {
  total: number;
  list: T[];
}

/** 对应 vo/EvalDatasetVO */
export interface EvalDataset {
  datasetId: string;
  targetType: EvalTargetType;
  /** targetType=plugin 时恒为 null */
  workflowId: string | null;
  /** targetType=workflow 时恒为 null */
  pluginId: string | null;
  /** 只有插件评测有值，等于 plugin_tool.code（裸名，如 get_current_time） */
  toolCode: string | null;
  name: string;
  description: string | null;
  /** 后端单独查了一次聚合，列表页不用自己数用例 */
  caseCount: number;
  createdAt: string;
}

/** 对应 vo/EvalCaseVO */
export interface EvalCase {
  caseId: string;
  name: string;
  /**
   * 插件评测里这就是**工具入参对象本身**（不套 args 外层）：
   * EvalServiceImpl:531 把它原样交给 pluginService.invokeTool。
   */
  input: ToolArgs;
  /** 断言集合，见 EvalExpect。后端要求非空对象，空对象会被 40000 挡在入库前 */
  expect: EvalExpect;
  /** 逗号分隔的原始字符串，后端不拆分。库里列宽 200 */
  tags: string | null;
  /** 后端建用例时硬编码 true（EvalServiceImpl:615），也没有开关接口 */
  enabled: boolean;
  createdAt: string;
}

/**
 * 断言集合：期望不是一个值，而是这个对象里的**键**（EvalScorer 逐键 switch）。
 *
 * 语义三条，都是后端定的：
 * - 全部键都要满足（AND），一条不过整条用例判失败。
 * - 写错的键名**判失败不判忽略**（EvalScorer:101），所以这里用具体字段而不是
 *   Record<string, unknown>：能在编码阶段就挡住拼错。
 * - maxTokens 在插件路径永远通过（runPluginCase 传进来的 tokens 恒为 null，
 *   scoreMaxTokens 把 null 当 0）。界面上不给它配入口，这里也就标成不推荐使用。
 */
export interface EvalExpect {
  /** 期望运行状态，取值同 EvalStatus 的后三种 */
  statusEquals?: EvalStatus;
  /** 输出序列化后的字符串里必须含这段 */
  contains?: string;
  /** 输出里不能含这段 */
  notContains?: string;
  /** 输出里要能 find 到这段正则（Java Pattern 语法） */
  regex?: string;
  /** 只校验 required 字段存在 + properties 里声明的 type，其余一律不看 */
  jsonSchema?: EvalJsonSchema;
  /** 端到端耗时上限，毫秒，必须正数 */
  maxDurationMs?: number;
  /** 后端支持但插件评测里恒为真，见上面注释 */
  maxTokens?: number;
  /** 期望这次调用**失败**且错误信息里含这段。坏入参用例靠它才有意义 */
  errorContains?: string;
}

/** EvalScorer:159-192 真正读的 JSON Schema 子集 */
export interface EvalJsonSchema {
  required?: string[];
  properties?: Record<string, { type?: JsonSchemaType }>;
}

/** typeMatches 认的七种，写别的直接判失败 */
export type JsonSchemaType = 'string' | 'number' | 'integer' | 'boolean' | 'object' | 'array' | 'null';

/** 对应 vo/EvalCaseResultVO 里的 scores 数组（后端是 JsonNode，落库前由 EvalScorer.toJson 拼好） */
export interface EvalScore {
  /** 断言键名；两条伪规则除外："expect"=没配断言，"run"=工作流没跑起来 */
  rule: string;
  passed: boolean;
  /** 人话说明。失败时后端会把实际输出截到 200 字拼在这里，是唯一的「实际值」来源 */
  detail: string;
}

/** 对应 vo/EvalRunVO */
export interface EvalRun {
  evalRunId: string;
  datasetId: string;
  targetType: EvalTargetType;
  workflowId: string | null;
  pluginId: string | null;
  toolCode: string | null;
  /** 插件评测恒为 null */
  workflowVersion: number | null;
  status: EvalStatus;
  /** 提交时固化的用例数，进度条的分母 */
  total: number;
  /**
   * 这四个数只在批次结束时一次性回写（EvalServiceImpl:439-453）。
   * running 期间读到的永远是 0，真实进度只能数 results 的行数。
   */
  passed: number;
  failed: number;
  skipped: number;
  /** passed/(passed+failed)，后端算，4 位小数，skipped 不进分母。done==0 时是 0 */
  passRate: number;
  /** 插件路径不记 token，恒为 0 */
  totalTokens: number;
  /** 中止原因，未中止为 null */
  haltedReason: string | null;
  startedAt: string;
  /** running 期间为 null */
  endedAt: string | null;
}

/** 对应 vo/EvalCaseResultVO。后端存了 output 和 traceId 但**没有放进 VO**，所以界面拿不到 */
export interface EvalCaseResult {
  caseId: string;
  /** 冗余的用例名，用例被删掉之后批次结果仍然读得通 */
  caseName: string | null;
  /** 插件评测恒为 null（没有工作流运行可跳） */
  workflowRunId: string | null;
  status: EvalStatus;
  passed: boolean;
  durationMs: number | null;
  /** 插件评测恒为 null */
  totalTokens: number | null;
  scores: EvalScore[];
  /** 只有整条用例判失败时才有值，内容是「N/M 条断言未通过：键名列表」 */
  errorMessage: string | null;
}

/** POST /eval/plugin/datasets，对应 dto/CreatePluginEvalDatasetRequestDTO */
export interface CreatePluginDatasetRequest {
  /** plugin.id，字符串雪花 */
  pluginId: string;
  /** plugin_tool.code，裸名。后端按 pluginId + code 反查工具，且必须 status=active */
  toolCode: string;
  /** @Size 上限 100 */
  name: string;
  /** 上限 500 */
  description?: string;
}

/** POST /eval/datasets/{datasetId}/cases，对应 dto/CreateEvalCaseRequestDTO */
export interface CreateEvalCaseRequest {
  /** 上限 100 */
  name: string;
  input: ToolArgs;
  expect: EvalExpect;
  /** 逗号分隔，上限 200 */
  tags?: string;
}

/**
 * POST /eval/{plugin/}datasets/{datasetId}/runs，对应 dto/StartEvalRunRequestDTO。
 *
 * 后端注释写的是「连续失败多少条就中止」，但实现读的是**累计**失败数
 * （EvalServiceImpl:420 判的是 failed >= maxFailures，failed 从不清零）。
 * 界面文案按实现写，别按注释写。
 */
export interface StartEvalRunOptions {
  /** 0 或不传 = 不中止 */
  maxFailures?: number;
}

/*
 * 后端接口清单（前缀 /api 由 context-path 带来，这里写 /eval 起头就够了）：
 *
 *   POST   /eval/plugin/datasets                    建插件评测集
 *   GET    /eval/plugin/datasets?pluginId=          我的插件评测集（按 created_by 过滤）
 *   DELETE /eval/datasets/{datasetId}               软删（历史批次仍可追溯）
 *   GET    /eval/datasets/{datasetId}/cases         用例列表
 *   POST   /eval/datasets/{datasetId}/cases         建用例
 *   POST   /eval/datasets/{datasetId}/cases/import  批量导入（前端未接，入口已撤）
 *   DELETE /eval/datasets/{datasetId}/cases/{caseId} 删用例（物理删）
 *   POST   /eval/plugin/datasets/{datasetId}/runs   发起跑批，立即返回 running 批次
 *   GET    /eval/runs/{evalRunId}                   进度与汇总
 *   GET    /eval/runs/{evalRunId}/results           逐条结果
 *
 * 后端**没有**的能力，界面不要装出来（docs/68 的方案里写了，但代码里没有）：
 * 批次历史列表、用例改名/改内容、数据集改名、中止批次、关键词筛选、分页、
 * 结果里的实际输出与 traceId、单条试跑、只重跑失败项、两次批次对比、导出。
 */
