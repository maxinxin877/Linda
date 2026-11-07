/**
 * 把一条链路摊平成时间轴上的行（span）。
 *
 * 为什么单独抽出来：画布只负责画，时间换算与"这段到底算谁的"是纯逻辑，
 * 混在组件里会导致每次调样式都要动数据逻辑。这里也不做任何格式化，
 * 数值一律保留毫秒原值，格式化交给展示层。
 *
 * 语义约定（画布的全部正确性都建立在这几条上）：
 * - 横轴是"相对链路开始时刻的偏移"，不是绝对时间。绝对时间在不同时区的机器上会错位。
 * - 对话本身是第 0 层；插件、检索、工作流是第 1 层；工作流节点是第 2 层。
 * - "等待首 token"与"生成"是对话行内部的两段，不是第 1 层：它们与插件/检索在时间上重叠，
 *   如果也画成独立行，读者会误以为它们是串行发生的。
 */

import type {
  TraceItem,
  TracePluginInvocation,
  TraceRetrieval,
  TraceWorkflowNode,
  TraceWorkflowRun,
} from '../api/traces';

export type SpanKind =
  | 'conversation'
  | 'llm-wait'
  | 'llm-gen'
  | 'plugin'
  | 'retrieval'
  | 'workflow'
  | 'node';

/** 画布上只用这四种颜色语义，不再细分 */
export type SpanStatus = 'success' | 'failed' | 'running' | 'neutral';

export type SpanDetail =
  | { type: 'conversation'; trace: TraceItem }
  | { type: 'segment'; segment: 'wait' | 'gen'; ms: number; trace: TraceItem; childCalls: number }
  | { type: 'plugin'; plugin: TracePluginInvocation }
  | { type: 'retrieval'; retrieval: TraceRetrieval }
  | { type: 'workflow'; run: TraceWorkflowRun }
  | { type: 'node'; run: TraceWorkflowRun; node: TraceWorkflowNode };

export interface TraceSpan {
  id: string;
  kind: SpanKind;
  /** 行标题，人话 */
  title: string;
  /** 行副标题，放 toolCode / nodeType 这类标识 */
  sub?: string;
  status: SpanStatus;
  startMs: number;
  durationMs: number;
  depth: number;
  detail: SpanDetail;
}

export interface TraceTimeline {
  spans: TraceSpan[];
  /** 横轴总长；链路还在跑时用"最后一刻已知时间"兜底 */
  totalMs: number;
  /** 首 token 时刻；null 表示这轮没产出 token */
  ttftMs: number | null;
  /** 等待首 token 期间触发的调用数，用来解释"这段时间模型在等什么" */
  callsDuringWait: number;
}

function toEpoch(iso?: string | null): number | null {
  if (!iso) return null;
  const ms = Date.parse(iso);
  return Number.isNaN(ms) ? null : ms;
}

function clamp(value: number, min: number, max: number): number {
  return Math.min(Math.max(value, min), max);
}

function pluginStatus(status: string): SpanStatus {
  if (status === 'success') return 'success';
  if (status === 'failed') return 'failed';
  return 'neutral';
}

function runStatus(status?: string | null): SpanStatus {
  if (status === 'success') return 'success';
  if (status === 'failed') return 'failed';
  if (status === 'running') return 'running';
  return 'neutral';
}

/**
 * 链路自身的状态（全大写）。
 * 超时按失败对待：对使用者来说"超时"和"失败"是同一件事的一半——这轮没拿到结果；
 * 已中断单独给中性色，因为那是主动取消，不是错误。
 */
function traceStatus(status?: string | null): SpanStatus {
  if (status === 'SUCCEEDED') return 'success';
  if (status === 'FAILED' || status === 'TIMEOUT') return 'failed';
  if (status === 'RUNNING') return 'running';
  return 'neutral';
}

/**
 * 单次调用的起点偏移。
 * 起点早于链路开始的脏数据（跨天补写、时钟漂移）会被压到 0，
 * 但原值保留在 detail 里，检视面板照实展示，不做二次篡改。
 */
function offsetOf(base: number | null, iso?: string | null): number {
  const at = toEpoch(iso);
  if (base == null || at == null) return 0;
  return Math.max(0, at - base);
}

/**
 * 单次调用的耗时。
 * 优先用后端算好的 durationMs；工作流节点常常是 0（快），
 * 这时用起止时间补出来，避免画布上出现"零宽"的不可见行。
 */
function durationOf(
  durationMs: number | null | undefined,
  startIso?: string | null,
  endIso?: string | null
): number {
  if (durationMs != null && durationMs > 0) return durationMs;
  const start = toEpoch(startIso);
  const end = toEpoch(endIso);
  if (start != null && end != null && end >= start) return end - start;
  return durationMs ?? 0;
}

export function buildTraceTimeline(input: {
  trace: TraceItem;
  plugins: TracePluginInvocation[];
  retrievals: TraceRetrieval[];
  runs: TraceWorkflowRun[];
}): TraceTimeline {
  const { trace, plugins, retrievals, runs } = input;
  const base = toEpoch(trace.startedAt);

  // 总长的三种情形：已结束用后端算好的；还在跑用"现在"；连开始时间都没有就退化成 1ms，
  // 让画布至少能画出结构而不是除零。
  const finished = toEpoch(trace.finishedAt);
  let totalMs = trace.durationMs ?? 0;
  if (totalMs <= 0 && base != null && finished != null) {
    totalMs = Math.max(0, finished - base);
  }
  if (totalMs <= 0) {
    const childEnds = [
      ...plugins.map((p) => offsetOf(base, p.startedAt) + durationOf(p.durationMs, p.startedAt, p.finishedAt)),
      ...retrievals.map((r) => offsetOf(base, r.createdAt) + durationOf(r.latencyMs, r.createdAt, null)),
      ...runs.map((r) => offsetOf(base, r.startedAt) + durationOf(r.durationMs, r.startedAt, r.endedAt)),
    ];
    totalMs = childEnds.length ? Math.max(...childEnds) : 0;
  }
  const axisMs = totalMs > 0 ? totalMs : 1;

  const children: TraceSpan[] = [];

  plugins.forEach((p) => {
    children.push({
      id: `plugin-${p.id}`,
      kind: 'plugin',
      title: p.pluginName ?? `插件 ${p.pluginId ?? '—'}`,
      sub: p.toolCode,
      status: pluginStatus(p.status),
      startMs: clamp(offsetOf(base, p.startedAt), 0, axisMs),
      durationMs: durationOf(p.durationMs, p.startedAt, p.finishedAt),
      depth: 1,
      detail: { type: 'plugin', plugin: p },
    });
  });

  retrievals.forEach((r) => {
    const missed = (r.returnedCount ?? 0) === 0;
    children.push({
      id: `retrieval-${r.id}`,
      kind: 'retrieval',
      title: r.queryText ? `「${r.queryText}」` : '知识库检索',
      sub: missed ? '未命中' : `命中 ${r.returnedCount}`,
      // 未命中不算失败，是正常结果，所以给中性色；给红色会让人误判为报错
      status: missed ? 'neutral' : 'success',
      startMs: clamp(offsetOf(base, r.createdAt), 0, axisMs),
      durationMs: durationOf(r.latencyMs, r.createdAt, null),
      depth: 1,
      detail: { type: 'retrieval', retrieval: r },
    });
  });

  runs.forEach((run) => {
    const runStart = clamp(offsetOf(base, run.startedAt), 0, axisMs);
    children.push({
      id: `run-${run.id}`,
      kind: 'workflow',
      title: run.workflowName ?? `工作流 ${run.workflowId ?? '—'}`,
      sub: `${run.nodes.length} 个节点`,
      status: runStatus(run.status),
      startMs: runStart,
      durationMs: durationOf(run.durationMs, run.startedAt, run.endedAt),
      depth: 1,
      detail: { type: 'workflow', run },
    });

    run.nodes.forEach((node) => {
      // 节点自己的开始时间可能缺（老数据），退化到运行起点，至少位置不错
      const nodeStart = toEpoch(node.startedAt) != null ? offsetOf(base, node.startedAt) : runStart;
      children.push({
        id: `node-${node.id}`,
        kind: 'node',
        title: node.nodeId ?? '节点',
        sub: node.nodeType ?? undefined,
        status: runStatus(node.status),
        startMs: clamp(nodeStart, 0, axisMs),
        durationMs: durationOf(node.durationMs, node.startedAt, node.endedAt),
        depth: 2,
        detail: { type: 'node', run, node },
      });
    });
  });

  // 同一起点按层级再按原始顺序，保证每次渲染的行序稳定（行序跳动会让人以为数据变了）
  children.sort((a, b) => a.startMs - b.startMs || a.depth - b.depth);

  const rawTtft = trace.firstTokenMs;
  const ttftMs = rawTtft != null ? clamp(rawTtft, 0, axisMs) : null;
  const callsDuringWait =
    ttftMs == null
      ? 0
      : children.filter((s) => s.depth === 1 && s.startMs < ttftMs).length;

  const spans: TraceSpan[] = [
    {
      id: 'conversation',
      kind: 'conversation',
      title: '这一轮对话',
      status: traceStatus(trace.status),
      startMs: 0,
      durationMs: axisMs,
      depth: 0,
      detail: { type: 'conversation', trace },
    },
    ...children,
  ];

  return { spans, totalMs: axisMs, ttftMs, callsDuringWait };
}

/** 首 token 前后两段，单独给检视面板与画布用 */
export function splitByFirstToken(
  timeline: TraceTimeline
): { waitMs: number; genMs: number } | null {
  if (timeline.ttftMs == null) return null;
  return {
    waitMs: timeline.ttftMs,
    genMs: Math.max(0, timeline.totalMs - timeline.ttftMs),
  };
}