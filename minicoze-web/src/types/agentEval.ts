// minicoze-web/src/types/agentEval.ts
//
// 逐字段对齐后端 com.minicoze.server.evaluation.vo.*（maxinxin 的 16 接口实现，commit 8a0062b）。
// 这一套是「智能体评测」，和已经上线的插件评测（types/pluginEval.ts）是两条独立的线，
// 字段名、状态机、路径前缀都不通用，不要互相借用。
//
// 五条硬约束：
// - 所有 id 是 19 位雪花，一律按字符串处理。写 number 会在比较时静默失效（超过 2^53），
//   也禁止 Number() 转换。
// - 路径在 /v1/eval 下，属 JWT 域：4xxxx 走 HTTP 200 + body.code，现有 unwrap 已经处理。
// - 时间统一 yyyy-MM-dd HH:mm:ss，交给 utils/formatDateTime.ts。
// - 后端分数用 BigDecimal 序列化成 JSON number，可能为 null（无有效分），别当 0 渲染。
// - 详情接口里条目是分页的（itemPage/itemPageSize），itemTotal 才是总数，items 只是当前页。

/** 评估器类型：模型评估（LLM 按 prompt 打分）/ 代码评估（写打分函数） */
export type EvaluatorType = 'model' | 'code';

/**
 * 实验状态机：queued → running → succeeded / partial / failed。
 *
 * partial 是「部分条目失败、其余有分」，不是失败，界面不能按红色错误渲染。
 * 终态只有这三个，前端轮询到非 queued/running 就该停。
 */
export type ExperimentStatus = 'queued' | 'running' | 'succeeded' | 'partial' | 'failed';

/** 单条条目的执行状态：正常出分 / 执行失败（超时、评估器报错、上游失败） */
export type ItemStatus = 'scored' | 'failed';

/** 分数区间。模型评估默认 0–100，代码评估默认 0–1 */
export interface ScoreRange {
  min: number;
  max: number;
}

/** 列表接口的 data 外壳：对应后端 PageResponseVO */
export interface EvalPage<T> {
  list: T[];
  total: number;
  page: number;
  pageSize: number;
  /** page * pageSize < total，后端算好后直接给，前端不用自己推 */
  hasMore: boolean;
}

// ---------------------------------------------------------------- 评测集

/** 评测集列表项 */
export interface DatasetVO {
  id: string;
  name: string;
  description: string | null;
  itemCount: number;
  createdAt: string;
}

/**
 * 评测集详情：GET /v1/eval/datasets/{id}?itemPage=1&itemPageSize=100
 *
 * 后端条目分页（默认 100、上限 200）：itemTotal 是总数，items 是当前页。
 */
export interface DatasetDetailVO {
  id: string;
  name: string;
  description: string | null;
  itemTotal: number;
  createdAt: string;
  updatedAt: string;
  items: DatasetItemVO[];
}

/** 评测集里的一条测试数据 */
export interface DatasetItemVO {
  id: string;
  input: string;
  expectedOutput: string | null;
  remark: string | null;
  createdAt: string;
}

export interface CreateDatasetRequest {
  name: string;
  description?: string;
}

/** PATCH 语义：不传的字段保持原值，所以全部可选 */
export interface UpdateDatasetRequest {
  name?: string;
  description?: string;
}

export interface DatasetItemInput {
  input: string;
  expectedOutput?: string;
  remark?: string;
}

/** 单次最多 50 条，超出后端返回 40000 */
export interface CreateDatasetItemsRequest {
  items: DatasetItemInput[];
}

export interface DatasetQuery {
  page?: number;
  pageSize?: number;
  /** 按名称模糊 */
  keyword?: string;
}

/** 详情接口的条目的分页参数 */
export interface DatasetItemQuery {
  itemPage?: number;
  itemPageSize?: number;
}

// ---------------------------------------------------------------- 评估器

/** type = model 时的 config */
export interface ModelEvaluatorConfig {
  modelId: string;
  /** 评估提示词，可用占位符 {{input}} {{expectedOutput}} {{actualOutput}} */
  prompt: string;
  scoreRange?: ScoreRange;
}

/** type = code 时的 config。language 目前只有 python */
export interface CodeEvaluatorConfig {
  language: 'python';
  /** 必须定义 evaluate(input_text, expected_output, actual_output) 并返回 (score, reason) */
  code: string;
  scoreRange?: ScoreRange;
}

/**
 * 评估器详情里 config 的形状。
 *
 * 后端 EvaluatorDetailVO.config 是原样透传的裸配置对象（Map<String,Object>），
 * 不带外层的 type / config 包装 —— 类型由同级的 type 字段决定。
 * 别写成 { type, config }，取 detail.config.config 会拿到 undefined。
 */
export type EvaluatorConfig = ModelEvaluatorConfig | CodeEvaluatorConfig;

/** 评估器列表项。列表不返回 config（提示词与代码正文较长），要正文走详情 */
export interface EvaluatorVO {
  id: string;
  name: string;
  type: EvaluatorType;
  description: string | null;
  scoreRange: ScoreRange;
  createdAt: string;
}

export interface EvaluatorDetailVO extends EvaluatorVO {
  config: EvaluatorConfig;
  updatedAt: string;
}

export interface CreateEvaluatorRequest {
  name: string;
  description?: string;
  type: 'model';
  config: ModelEvaluatorConfig;
}

export interface CreateCodeEvaluatorRequest {
  name: string;
  description?: string;
  type: 'code';
  config: CodeEvaluatorConfig;
}

export type EvaluatorRequest = CreateEvaluatorRequest | CreateCodeEvaluatorRequest;

/** PATCH 语义，name / description / config 都可只改其一。改 type 必须同时给 config（后端 40000） */
export type UpdateEvaluatorRequest = Partial<{
  name: string;
  description: string;
  config: ModelEvaluatorConfig | CodeEvaluatorConfig;
}>;

export interface EvaluatorQuery {
  page?: number;
  pageSize?: number;
  type?: EvaluatorType;
  keyword?: string;
}

// ---------------------------------------------------------------- 实验

/** 发起实验：评测集 + 评测对象（智能体）+ 至少一个评估器 */
export interface StartExperimentRequest {
  datasetId: string;
  /** 必须属于当前用户且已发布 */
  agentId: string;
  /** 固定本次评测使用的已发布版本 */
  publishedVersionId?: string;
  caseId?: string;
  evaluatorIds: string[];
  /** 缺省后端取「{评测集名}」 */
  name?: string;
}

/** 发起实验的返回体，只有 id 和初始状态，要进度得轮询详情 */
export interface StartExperimentResult {
  experimentId: string;
  status: ExperimentStatus;
}

export interface ExperimentVO {
  id: string;
  name: string;
  datasetId: string;
  datasetName: string;
  agentId: string;
  publishedVersionId: string | null;
  /**
   * 发布版本号（v3 里的 3）。
   * 19 位版本 ID 对用户没有意义，展示时优先用这个；老数据可能为 null。
   * 只有详情接口返回，列表接口没有这个字段。
   */
  publishedVersionNo?: number | null;
  caseId: string | null;
  agentName: string;
  /** 列表里只有 id，没有评估器名字 */
  evaluatorIds: string[];
  status: ExperimentStatus;
  /** 条目总数 */
  totalItems: number;
  /** 成功出分的条目数 */
  scoredItems: number;
  /** 执行失败的条目数（超时、评估器报错、上游失败） */
  failedItems: number;
  /** 已按各评估器分数区间归一化到 0–1 的平均值 */
  averageScore: number | null;
  /** 实验整体失败的原因（引擎异常兜底），不是条目级错误 */
  errorMessage: string | null;
  startedAt: string | null;
  finishedAt: string | null;
  createdAt: string;
}

/** 单个评估器对单条条目的打分结果 */
export interface ExperimentScoreVO {
  evaluatorId: string;
  evaluatorName: string;
  evaluatorType: EvaluatorType;
  /** 原始分，量纲由 scoreRange 决定，不是 0–1 */
  score: number | null;
  scoreRange: ScoreRange;
  reason: string | null;
  status: ItemStatus;
  /** status=failed 时的评估器报错 */
  errorMessage: string | null;
}

/** 逐条得分：一条条目 × 全部评估器 */
export interface ExperimentItemVO {
  itemId: string;
  input: string;
  expectedOutput: string | null;
  actualOutput: string | null;
  status: ItemStatus;
  durationMs: number | null;
  tokens: number | null;
  traceId: string | null;
  /** status=failed 时才有值；后端写死 "50000"（不是响应信封的 code） */
  errorCode: string | null;
  errorMessage: string | null;
  scores: ExperimentScoreVO[];
}

/**
 * 实验详情：比列表多 items。
 * 后端 ExperimentDetailVO 不返回 createdAt；这里 extends ExperimentVO 会带上该字段，
 * 仅作类型复用，页面不要依赖它。
 */
export interface ExperimentDetailVO extends ExperimentVO {
  items: ExperimentItemVO[];
}

/** 单个评估器在本次实验里的汇总 */
export interface EvaluatorSummaryVO {
  evaluatorId: string;
  evaluatorName: string;
  evaluatorType: EvaluatorType;
  averageScore: number | null;
  scoredItems: number;
  failedItems: number;
}

export interface ExperimentSummaryVO {
  totalItems: number;
  scoredItems: number;
  failedItems: number;
  averageScore: number | null;
  evaluatorSummaries: EvaluatorSummaryVO[];
}

/** 报告里的条目摘要：对应后端 ItemBrief */
export interface ReportItemVO {
  itemId: string;
  input: string;
  actualOutput: string | null;
  status: ItemStatus;
  errorCode: string | null;
  errorMessage: string | null;
  /** 归一化到 0–1 的最低分，worstItems 按它升序排 */
  minNormalizedScore: number | null;
  scores: Array<{
    evaluatorName: string;
    score: number | null;
    scoreRangeMin: number | null;
    scoreRangeMax: number | null;
    reason: string | null;
    status: ItemStatus;
  }>;
}

/** 实验报告：对应后端 EvalReportVO，与详情同源但按「问题优先」重排 */
export interface ExperimentReportVO {
  experimentId: string;
  name: string;
  datasetName: string;
  agentName: string;
  status: ExperimentStatus;
  finishedAt: string | null;
  summary: ExperimentSummaryVO;
  /** 得分最低的条目，默认前 10 条，低分在前 */
  worstItems: ReportItemVO[];
  /** 执行失败的条目 */
  failedItems: ReportItemVO[];
}

export interface ExperimentQuery {
  page?: number;
  pageSize?: number;
  datasetId?: string;
  agentId?: string;
}
