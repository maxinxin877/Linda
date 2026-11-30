// minicoze-web/src/api/agentEvalMock.ts
//
// 后端 /v1/eval/** 这套接口目前一行都没实现（Java 侧只有 humei 的 /eval 插件跑批，
// Python 侧搜 evaluator/experiment 零命中），文档 §10 也写明「契约先行，前端用 Mock 并行开发」。
// 这份假数据就是那个并行开发的数据源：函数签名与 api/agentEval.ts 里的真实调用逐一对应，
// 后端上线后把 api/agentEval.ts 顶部的 USE_MOCK 改成 false 即可整体切走，页面代码一行不动。
//
// 刻意模拟了三件真接口才有的行为，否则页面验不出问题：
// - 实验状态机真的会随时间推进（queued → running → 终态），条目一条条出分，轮询才有东西可看；
// - 分数在创建时就一次性算好存下，轮询只按时间「揭示」已完成几条，所以同一个实验反复查数字不会跳变；
// - 参数校验按文档 §7 的错误码抛（40000 / 40400），走的是同一个 ApiError，页面的错误态能验。
import { ApiError } from '../utils/request';
import type {
  CodeEvaluatorConfig,
  CreateDatasetItemsRequest,
  CreateDatasetRequest,
  DatasetDetailVO,
  DatasetItemInput,
  DatasetItemVO,
  DatasetQuery,
  DatasetVO,
  EvaluatorQuery,
  EvaluatorRequest,
  EvaluatorDetailVO,
  EvaluatorVO,
  EvalPage,
  ExperimentDetailVO,
  ExperimentItemVO,
  ExperimentQuery,
  ExperimentReportVO,
  ExperimentScoreVO,
  ExperimentStatus,
  ExperimentVO,
  ModelEvaluatorConfig,
  ScoreRange,
  StartExperimentRequest,
  StartExperimentResult,
  UpdateDatasetRequest,
  UpdateEvaluatorRequest
} from '../types/agentEval';

interface MockDataset {
  id: string;
  name: string;
  description: string | null;
  createdAt: string;
  items: DatasetItemVO[];
}

interface MockEvaluator {
  id: string;
  name: string;
  type: 'model' | 'code';
  description: string | null;
  scoreRange: ScoreRange;
  createdAt: string;
  config: ModelEvaluatorConfig | CodeEvaluatorConfig;
}

interface MockExperiment {
  id: string;
  name: string;
  datasetId: string;
  datasetName: string;
  agentId: string;
  agentName: string;
  evaluatorIds: string[];
  createdAtMs: number;
  /** 创建时一次性算好，之后只按时间揭示，不重算 */
  itemResults: ExperimentItemVO[];
  /** 全部条目跑完之后的终态 */
  terminalStatus: ExperimentStatus;
  startedAt: string;
  finishedAt: string;
  createdAt: string;
}

const QUEUED_MS = 1200;
const PER_ITEM_MS = 900;

let idSeq = 0;

function nextId(prefix: string): string {
  idSeq += 1;
  return `${prefix}${Date.now()}${String(idSeq).padStart(3, '0')}`;
}

function nowText(offsetMs = 0): string {
  const date = new Date(Date.now() + offsetMs);
  const pad = (value: number) => String(value).padStart(2, '0');
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())} `
    + `${pad(date.getHours())}:${pad(date.getMinutes())}:${pad(date.getSeconds())}`;
}

function latency(): Promise<void> {
  return new Promise((resolve) => setTimeout(resolve, 120));
}

function badRequest(message: string): never {
  throw new ApiError(message, 40000);
}

function notFound(message: string): never {
  throw new ApiError(message, 40400);
}

/** 归一化到 0–1：文档 §5.14 的 averageScore 就是这个口径 */
function normalize(score: number, range: ScoreRange): number {
  const span = range.max - range.min;
  if (span <= 0) return 0;
  return Math.min(1, Math.max(0, (score - range.min) / span));
}

// ---------------------------------------------------------------- 种子数据

const datasets: MockDataset[] = [
  {
    id: '2123000000000000001',
    name: '退货政策回归集',
    description: '线上真实问法抽样',
    createdAt: nowText(-86400000),
    items: [
      { id: '2123000000000000101', input: '签收后能退吗', expectedOutput: '签收后 7 日内可无理由退货', remark: '', createdAt: nowText(-86400000) },
      { id: '2123000000000000102', input: '退款多久到账', expectedOutput: '3 个工作日内原路到账', remark: '', createdAt: nowText(-86400000) },
      { id: '2123000000000000103', input: '拆封了还能退吗', expectedOutput: '不影响二次销售即可退', remark: '易错', createdAt: nowText(-86400000) },
      { id: '2123000000000000104', input: '运费谁出', expectedOutput: '无理由退货运费由买家承担', remark: '', createdAt: nowText(-86400000) }
    ]
  },
  {
    id: '2123000000000000002',
    name: '冒烟集（还没放数据）',
    description: null,
    createdAt: nowText(-3600000),
    items: []
  }
];

const evaluators: MockEvaluator[] = [
  {
    id: '2123000000000002001',
    name: '准确性评估',
    type: 'model',
    description: '判断回答是否覆盖了预期输出的要点',
    scoreRange: { min: 0, max: 100 },
    createdAt: nowText(-82800000),
    config: {
      modelId: '',
      prompt: '你是评测专家。\n用户预期回答：{{expectedOutput}}\n智能体实际回答：{{actualOutput}}\n请判断实际回答是否满足预期，0-100 打分并说明理由。',
      scoreRange: { min: 0, max: 100 }
    }
  },
  {
    id: '2123000000000002002',
    name: '格式校验',
    type: 'code',
    description: '检查回答里有没有给出具体期限',
    scoreRange: { min: 0, max: 1 },
    createdAt: nowText(-82800000),
    config: {
      language: 'python',
      code: "def evaluate(input_text, expected_output, actual_output):\n    if not actual_output:\n        return 0, '没有返回内容'\n    if '7' in actual_output:\n        return 1, '包含退货期限'\n    return 0, '未包含退货期限'",
      scoreRange: { min: 0, max: 1 }
    }
  }
];

/** 创建时预生成逐条结果；seed 决定分数，保证同一实验反复查数字一致 */
function buildItemResults(
  items: DatasetItemVO[],
  chosen: MockEvaluator[],
  failedIndex: number | null
): ExperimentItemVO[] {
  return items.map((item, index) => {
    const failed = failedIndex !== null && index === failedIndex;
    const scores: ExperimentScoreVO[] = chosen.map((evaluator, evaluatorIndex) => {
      if (failed) {
        return {
          evaluatorId: evaluator.id,
          evaluatorName: evaluator.name,
          evaluatorType: evaluator.type,
          score: null,
          scoreRange: evaluator.scoreRange,
          reason: null,
          status: 'failed',
          errorMessage: '评估器执行失败（Mock）'
        };
      }
      const raw = evaluator.type === 'model'
        ? 95 - ((index * 17 + evaluatorIndex * 5) % 70)
        : (index + evaluatorIndex) % 4 === 0 ? 0 : 1;
      return {
        evaluatorId: evaluator.id,
        evaluatorName: evaluator.name,
        evaluatorType: evaluator.type,
        score: raw,
        scoreRange: evaluator.scoreRange,
        reason: evaluator.type === 'model'
          ? (raw >= 70 ? '回答覆盖了预期输出的要点' : '缺少关键限定条件，只答了一半')
          : (raw === 1 ? '包含退货期限' : '未包含退货期限'),
        status: 'scored',
        errorMessage: null
      };
    });

    if (failed) {
      return {
        itemId: item.id,
        input: item.input,
        expectedOutput: item.expectedOutput,
        actualOutput: null,
        status: 'failed',
        durationMs: 30000,
        tokens: null,
        traceId: null,
        errorCode: '50002',
        errorMessage: '智能体调用超时，未拿到回答',
        scores
      };
    }

    return {
      itemId: item.id,
      input: item.input,
      expectedOutput: item.expectedOutput,
      actualOutput: `${item.expectedOutput ?? ''}（实际回答，Mock 生成）`,
      status: 'scored',
      durationMs: 620 + index * 140,
      tokens: 260 + index * 35,
      traceId: null,
      errorCode: null,
      errorMessage: null,
      scores
    };
  });
}

/** 已完成条目 → 四个计数与归一化平均分 */
function aggregate(doneResults: ExperimentItemVO[]): Pick<
  ExperimentVO,
  'totalItems' | 'scoredItems' | 'failedItems' | 'averageScore'
> {
  const normalized: number[] = [];
  let scored = 0;
  let failed = 0;
  doneResults.forEach((item) => {
    if (item.status === 'failed') {
      failed += 1;
      return;
    }
    scored += 1;
    item.scores.forEach((score) => {
      if (score.score !== null) normalized.push(normalize(score.score, score.scoreRange));
    });
  });
  return {
    totalItems: doneResults.length,
    scoredItems: scored,
    failedItems: failed,
    averageScore: normalized.length === 0
      ? null
      : Number((normalized.reduce((sum, value) => sum + value, 0) / normalized.length).toFixed(4))
  };
}

/** 按已耗时算出「跑到第几条了」，模拟异步执行 */
function progressOf(exp: MockExperiment): { done: number; status: ExperimentStatus } {
  const elapsed = Date.now() - exp.createdAtMs;
  if (elapsed < QUEUED_MS) return { done: 0, status: 'queued' };
  const done = Math.min(
    exp.itemResults.length,
    Math.floor((elapsed - QUEUED_MS) / PER_ITEM_MS) + 1
  );
  if (done < exp.itemResults.length) return { done, status: 'running' };
  return { done, status: exp.terminalStatus };
}

function toVO(exp: MockExperiment): ExperimentVO {
  const { done, status } = progressOf(exp);
  const counts = aggregate(exp.itemResults.slice(0, done));
  return {
    id: exp.id,
    name: exp.name,
    datasetId: exp.datasetId,
    datasetName: exp.datasetName,
    agentId: exp.agentId,
    publishedVersionId: null,
    caseId: null,
    agentName: exp.agentName,
    evaluatorIds: exp.evaluatorIds,
    status,
    ...counts,
    errorMessage: null,
    startedAt: exp.startedAt,
    finishedAt: status === 'queued' || status === 'running' ? null : exp.finishedAt,
    createdAt: exp.createdAt
  };
}

const seedFinished: MockExperiment = (() => {
  const chosen = [evaluators[0], evaluators[1]];
  return {
    id: '2123000000000003001',
    name: '退货助手 v2 回归',
    datasetId: datasets[0].id,
    datasetName: datasets[0].name,
    agentId: '2119381890632253441',
    agentName: '退货助手',
    evaluatorIds: chosen.map((item) => item.id),
    createdAtMs: Date.now() - 120000,
    itemResults: buildItemResults(datasets[0].items, chosen, null),
    terminalStatus: 'succeeded',
    startedAt: nowText(-120000),
    finishedAt: nowText(-70000),
    createdAt: nowText(-120000)
  };
})();

const seedPartial: MockExperiment = (() => {
  const chosen = [evaluators[0]];
  return {
    id: '2123000000000003002',
    name: '退货助手 v1 基线',
    datasetId: datasets[0].id,
    datasetName: datasets[0].name,
    agentId: '2119381890632253441',
    agentName: '退货助手',
    evaluatorIds: chosen.map((item) => item.id),
    createdAtMs: Date.now() - 3600000,
    itemResults: buildItemResults(datasets[0].items, chosen, 1),
    terminalStatus: 'partial',
    startedAt: nowText(-3600000),
    finishedAt: nowText(-3540000),
    createdAt: nowText(-3600000)
  };
})();

const experiments: MockExperiment[] = [seedPartial, seedFinished];

// ---------------------------------------------------------------- 查找

function requireDataset(datasetId: string): MockDataset {
  const found = datasets.find((item) => item.id === datasetId);
  if (!found) notFound('评测集不存在，或不属于当前用户');
  return found;
}

function requireEvaluator(evaluatorId: string): MockEvaluator {
  const found = evaluators.find((item) => item.id === evaluatorId);
  if (!found) notFound('评估器不存在，或不属于当前用户');
  return found;
}

function requireExperiment(experimentId: string): MockExperiment {
  const found = experiments.find((item) => item.id === experimentId);
  if (!found) notFound('实验不存在，或不属于当前用户');
  return found;
}

function toDatasetVO(dataset: MockDataset): DatasetVO {
  return {
    id: dataset.id,
    name: dataset.name,
    description: dataset.description,
    itemCount: dataset.items.length,
    createdAt: dataset.createdAt
  };
}

function toEvaluatorVO(evaluator: MockEvaluator): EvaluatorVO {
  return {
    id: evaluator.id,
    name: evaluator.name,
    type: evaluator.type,
    description: evaluator.description,
    scoreRange: evaluator.scoreRange,
    createdAt: evaluator.createdAt
  };
}

/** 后端是 SQL 分页，这里同样按 page/pageSize 切片，total 给全量数 */
function paginate<T>(list: T[], page = 1, pageSize = 10): EvalPage<T> {
  const safePage = Math.max(1, page);
  const safeSize = Math.min(100, Math.max(1, pageSize));
  return {
    list: list.slice((safePage - 1) * safeSize, (safePage - 1) * safeSize + safeSize),
    total: list.length,
    page: safePage,
    pageSize: safeSize,
    hasMore: safePage * safeSize < list.length
  };
}

function validateConfig(request: EvaluatorRequest): ScoreRange {
  if (request.type === 'model') {
    const config = request.config as ModelEvaluatorConfig;
    if (!config.modelId) badRequest('model 类型必须选择打分模型');
    if (!config.prompt?.trim()) badRequest('评估提示词不能为空');
  } else {
    const config = request.config as CodeEvaluatorConfig;
    if (config.language !== 'python') badRequest('目前只支持 python');
    if (!config.code?.includes('def evaluate(')) {
      badRequest('打分函数必须定义 evaluate(input_text, expected_output, actual_output)');
    }
  }
  const range = request.config.scoreRange ?? (request.type === 'model'
    ? { min: 0, max: 100 }
    : { min: 0, max: 1 });
  if (range.max <= range.min) badRequest('分数区间非法：max 必须大于 min');
  return range;
}

// ---------------------------------------------------------------- 导出

export const mockAgentEval = {
  // ---------- 评测集 ----------

  createDataset(body: CreateDatasetRequest): Promise<DatasetVO> {
    if (!body.name?.trim()) return Promise.reject(new ApiError('名称不能为空', 40000));
    if (body.name.length > 64) return Promise.reject(new ApiError('名称不能超过 64 字符', 40000));
    const dataset: MockDataset = {
      id: nextId('2123'),
      name: body.name.trim(),
      description: body.description?.trim() || null,
      createdAt: nowText(),
      items: []
    };
    datasets.unshift(dataset);
    return latency().then(() => toDatasetVO(dataset));
  },

  listDatasets(query: DatasetQuery = {}): Promise<EvalPage<DatasetVO>> {
    const keyword = query.keyword?.trim().toLowerCase();
    const filtered = keyword
      ? datasets.filter((item) => item.name.toLowerCase().includes(keyword))
      : datasets;
    return latency().then(() => paginate(filtered.map(toDatasetVO), query.page, query.pageSize));
  },

  getDataset(datasetId: string): Promise<DatasetDetailVO> {
    const dataset = requireDataset(datasetId);
    return latency().then(() => toDetailShape(dataset));
  },

  updateDataset(datasetId: string, body: UpdateDatasetRequest): Promise<DatasetVO> {
    const dataset = requireDataset(datasetId);
    if (body.name !== undefined) {
      if (!body.name.trim()) badRequest('名称不能为空');
      dataset.name = body.name.trim();
    }
    if (body.description !== undefined) dataset.description = body.description.trim() || null;
    return latency().then(() => toDatasetVO(dataset));
  },

  deleteDataset(datasetId: string): Promise<void> {
    requireDataset(datasetId);
    const index = datasets.findIndex((item) => item.id === datasetId);
    // 级联删条目：items 挂在 dataset 对象上，splice 掉就一起没了
    datasets.splice(index, 1);
    return latency();
  },

  createDatasetItems(datasetId: string, body: CreateDatasetItemsRequest): Promise<DatasetItemVO[]> {
    const dataset = requireDataset(datasetId);
    const inputs = body.items ?? [];
    if (inputs.length === 0) badRequest('items 不能为空');
    if (inputs.length > 50) badRequest('单次最多新增 50 条');
    const created = inputs.map((input: DatasetItemInput) => ({
      id: nextId('2123'),
      input: input.input,
      expectedOutput: input.expectedOutput?.trim() || null,
      remark: input.remark?.trim() || null,
      createdAt: nowText()
    }));
    dataset.items.push(...created);
    return latency().then(() => created);
  },

  deleteDatasetItem(datasetId: string, itemId: string): Promise<void> {
    const dataset = requireDataset(datasetId);
    const index = dataset.items.findIndex((item) => item.id === itemId);
    if (index < 0) notFound('条目不存在');
    dataset.items.splice(index, 1);
    return latency();
  },

  // ---------- 评估器 ----------

  createEvaluator(body: EvaluatorRequest): Promise<EvaluatorVO> {
    if (!body.name?.trim()) badRequest('名称不能为空');
    if (body.name.length > 64) badRequest('名称不能超过 64 字符');
    const scoreRange = validateConfig(body);
    const evaluator: MockEvaluator = {
      id: nextId('2123'),
      name: body.name.trim(),
      type: body.type,
      description: body.description?.trim() || null,
      scoreRange,
      createdAt: nowText(),
      config: body.config
    };
    evaluators.unshift(evaluator);
    return latency().then(() => toEvaluatorVO(evaluator));
  },

  listEvaluators(query: EvaluatorQuery = {}): Promise<EvalPage<EvaluatorVO>> {
    let filtered = evaluators;
    if (query.type) filtered = filtered.filter((item) => item.type === query.type);
    const keyword = query.keyword?.trim().toLowerCase();
    if (keyword) filtered = filtered.filter((item) => item.name.toLowerCase().includes(keyword));
    return latency().then(() => paginate(filtered.map(toEvaluatorVO), query.page, query.pageSize));
  },

  getEvaluator(evaluatorId: string): Promise<EvaluatorDetailVO> {
    const evaluator = requireEvaluator(evaluatorId);
    return latency().then(() => ({
      ...toEvaluatorVO(evaluator),
      config: evaluator.config,
      updatedAt: evaluator.createdAt
    }));
  },

  updateEvaluator(evaluatorId: string, body: UpdateEvaluatorRequest): Promise<EvaluatorVO> {
    const evaluator = requireEvaluator(evaluatorId);
    if (body.name !== undefined) {
      if (!body.name.trim()) badRequest('名称不能为空');
      evaluator.name = body.name.trim();
    }
    if (body.description !== undefined) evaluator.description = body.description.trim() || null;
    if (body.config !== undefined) {
      evaluator.config = body.config;
      evaluator.scoreRange = validateConfig({
        name: evaluator.name,
        type: evaluator.type,
        config: body.config
      } as EvaluatorRequest);
    }
    return latency().then(() => toEvaluatorVO(evaluator));
  },

  deleteEvaluator(evaluatorId: string): Promise<void> {
    requireEvaluator(evaluatorId);
    const index = evaluators.findIndex((item) => item.id === evaluatorId);
    evaluators.splice(index, 1);
    return latency();
  },

  // ---------- 实验 ----------

  startExperiment(body: StartExperimentRequest): Promise<StartExperimentResult> {
    const dataset = requireDataset(body.datasetId);
    if (dataset.items.length === 0) badRequest('该评测集还没有条目，先添加数据');
    if (!body.agentId) badRequest('请选择评测对象');
    if (!body.evaluatorIds || body.evaluatorIds.length === 0) badRequest('至少选择一个评估器');

    const chosen = body.evaluatorIds.map(requireEvaluator);
    const createdAtMs = Date.now();
    const experiment: MockExperiment = {
      id: nextId('2123'),
      name: body.name?.trim() || dataset.name,
      datasetId: dataset.id,
      // 快照：之后改名、删条目都不影响这次实验的报告
      datasetName: dataset.name,
      agentId: body.agentId,
      agentName: '退货助手',
      evaluatorIds: chosen.map((item) => item.id),
      createdAtMs,
      itemResults: buildItemResults(dataset.items, chosen, null),
      terminalStatus: 'succeeded',
      startedAt: nowText(),
      finishedAt: nowText(dataset.items.length * PER_ITEM_MS + 2000),
      createdAt: nowText()
    };
    experiments.unshift(experiment);
    return latency().then(() => ({ experimentId: experiment.id, status: 'queued' as ExperimentStatus }));
  },

  listExperiments(query: ExperimentQuery = {}): Promise<EvalPage<ExperimentVO>> {
    let filtered = experiments;
    if (query.datasetId) filtered = filtered.filter((item) => item.datasetId === query.datasetId);
    if (query.agentId) filtered = filtered.filter((item) => item.agentId === query.agentId);
    return latency().then(() => paginate(filtered.map(toVO), query.page, query.pageSize));
  },

  getExperiment(experimentId: string): Promise<ExperimentDetailVO> {
    const experiment = requireExperiment(experimentId);
    return latency().then(() => {
      const { done, status } = progressOf(experiment);
      return {
        ...toVO(experiment),
        items: experiment.itemResults.slice(0, done)
      };
    });
  },

  getExperimentReport(experimentId: string): Promise<ExperimentReportVO> {
    const experiment = requireExperiment(experimentId);
    return latency().then(() => {
      const { done, status } = progressOf(experiment);
      const finished = done === experiment.itemResults.length;
      const doneResults = experiment.itemResults.slice(0, done);
      const counts = aggregate(doneResults);

      const scoreOf = (item: ExperimentItemVO): number => {
        const values = item.scores
          .filter((score) => score.score !== null)
          .map((score) => normalize(score.score as number, score.scoreRange));
        if (values.length === 0) return -1;
        return values.reduce((sum, value) => sum + value, 0) / values.length;
      };

      const summaries = experiment.evaluatorIds.map((evaluatorId) => {
        const evaluator = evaluators.find((item) => item.id === evaluatorId);
        const related = doneResults.flatMap((item) => item.scores.filter((score) => score.evaluatorId === evaluatorId));
        const scored = related.filter((score) => score.score !== null);
        return {
          evaluatorId,
          evaluatorName: evaluator?.name ?? '评估器已删除',
          evaluatorType: evaluator?.type ?? 'model',
          averageScore: scored.length === 0
            ? null
            : Number((scored.reduce((sum, score) => sum + normalize(score.score as number, score.scoreRange), 0) / scored.length).toFixed(4)),
          scoredItems: scored.length,
          failedItems: related.length - scored.length
        };
      });

      const toReportItem = (item: ExperimentItemVO) => ({
        itemId: item.itemId,
        input: item.input,
        actualOutput: item.actualOutput,
        status: item.status,
        errorCode: item.errorCode,
        errorMessage: item.errorMessage,
        minNormalizedScore: (() => {
          const values = item.scores
            .filter((score) => score.score !== null)
            .map((score) => normalize(score.score as number, score.scoreRange));
          return values.length === 0 ? null : Math.min(...values);
        })(),
        scores: item.scores.map((score) => ({
          evaluatorName: score.evaluatorName,
          score: score.score,
          scoreRangeMin: score.scoreRange.min,
          scoreRangeMax: score.scoreRange.max,
          reason: score.reason,
          status: score.status
        }))
      });

      const worst = doneResults
        .filter((item) => item.status === 'scored')
        .sort((a, b) => scoreOf(a) - scoreOf(b))
        .slice(0, 10)
        .map(toReportItem);

      return {
        experimentId: experiment.id,
        name: experiment.name,
        datasetName: experiment.datasetName,
        agentName: experiment.agentName,
        status,
        finishedAt: finished && status !== 'queued' && status !== 'running' ? experiment.finishedAt : null,
        summary: { ...counts, evaluatorSummaries: summaries },
        worstItems: worst,
        failedItems: doneResults.filter((item) => item.status === 'failed').map(toReportItem)
      };
    });
  }
};

function toDetailShape(dataset: MockDataset) {
  return {
    id: dataset.id,
    name: dataset.name,
    description: dataset.description,
    itemTotal: dataset.items.length,
    createdAt: dataset.createdAt,
    updatedAt: dataset.createdAt,
    items: dataset.items
  };
}
