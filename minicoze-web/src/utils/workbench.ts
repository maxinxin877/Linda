/**
 * 工作台的数值归一与展示辅助。
 *
 * 为什么需要归一这一层：后端把 Long 统一序列化成字符串（防 JS 精度丢失），
 * 所以 totalCount 是 "41" 而不是 41。直接在组件里 `Number(...)` 满天飞，
 * 迟早会有一处漏掉，得到 "41" + 1 = "411" 这种静默错值。
 * 统一在这里转成 number，组件只面对 number | null。
 */

import type { TraceItem, TraceStats } from '../api/traces';

/** 归一后的统计，全部是 number，可以直接参与算术与格式化 */
export interface WorkbenchStats {
  days: number;
  total: number;
  succeeded: number;
  failed: number;
  aborted: number;
  running: number;
  /** 0-100 整数；无已结束链路时为 null（不能显示 0%，会被读成"全挂了"） */
  successRate: number | null;
  totalTokens: number;
  avgTokens: number | null;
  avgFirstTokenMs: number | null;
  avgDurationMs: number | null;
  p50Ms: number | null;
  p95Ms: number | null;
  daily: Array<{ day: string; count: number; failed: number }>;
}

function num(value: string | number | null | undefined): number | null {
  if (value == null || value === '') return null;
  const parsed = typeof value === 'number' ? value : Number(value);
  return Number.isFinite(parsed) ? parsed : null;
}

function numOrZero(value: string | number | null | undefined): number {
  return num(value) ?? 0;
}

/** 把后端返回的字符串型统计转成可计算的数字 */
export function normalizeStats(raw: TraceStats | null | undefined): WorkbenchStats | null {
  if (!raw) return null;
  return {
    days: raw.days,
    total: numOrZero(raw.totalCount),
    succeeded: numOrZero(raw.succeededCount),
    failed: numOrZero(raw.failedCount),
    aborted: numOrZero(raw.abortedCount),
    running: numOrZero(raw.runningCount),
    successRate: raw.successRate == null ? null : Number(raw.successRate),
    totalTokens: numOrZero(raw.totalTokens),
    avgTokens: num(raw.avgTokens),
    avgFirstTokenMs: num(raw.avgFirstTokenMs),
    avgDurationMs: num(raw.avgDurationMs),
    p50Ms: num(raw.p50DurationMs),
    p95Ms: num(raw.p95DurationMs),
    daily: (raw.daily ?? []).map((point) => ({
      day: point.day,
      count: numOrZero(point.count),
      failed: numOrZero(point.failed),
    })),
  };
}

/** 一条"最近活动"要展示的最小信息集 */
export interface ActivityItem {
  traceId: string;
  /** 用户输入的首行摘要，空输入时给可读占位 */
  title: string;
  agentId: string | null;
  status: string;
  durationMs: number | null;
  firstTokenMs: number | null;
  llmCallCount: number | null;
  toolCallCount: number | null;
  referenceCount: number | null;
  totalTokens: number | null;
  startedAt: string;
  errorMessage: string | null;
}

/**
 * 把链路列表转成活动流。
 *
 * 只保留顶层链路（parentTraceId 为空）：工具/工作流内部再发起的子链路
 * 混进来会让"最近活动"看起来像是用户跑了一堆东西，那是噪音。
 */
export function toActivityItems(traces: TraceItem[], limit = 8): ActivityItem[] {
  return traces
    .filter((t) => !t.parentTraceId)
    .slice(0, limit)
    .map((t) => ({
      traceId: t.traceId,
      title: firstLine(t.inputText),
      agentId: t.agentId,
      status: t.status,
      durationMs: t.durationMs,
      firstTokenMs: t.firstTokenMs,
      llmCallCount: t.llmCallCount,
      toolCallCount: t.toolCallCount,
      referenceCount: t.referenceCount,
      totalTokens: t.totalTokens,
      startedAt: t.startedAt,
      errorMessage: t.errorMessage,
    }));
}

/** 取输入的首行并压掉多余空白；空输入给占位文案，不显示空白行 */
export function firstLine(text: string | null | undefined, max = 60): string {
  const trimmed = (text ?? '').replace(/\s+/g, ' ').trim();
  if (!trimmed) return '（无输入内容）';
  return trimmed.length > max ? `${trimmed.slice(0, max)}…` : trimmed;
}

/**
 * 相对时间：工作台上"3 分钟前"比"2026-11-07 15:02:11"更容易扫读。
 *
 * 🔴 超过 24 小时后按**日历天**算，不按经过小时数除以 24：
 * 11-05 21:12 到 11-07 15:20 只过了 42 小时，整除会得到 1 天 → "昨天"，
 * 但那其实是前天，用户一眼就知道算错了。
 */
export function relativeTime(iso: string, now: Date = new Date()): string {
  const at = Date.parse(iso);
  if (Number.isNaN(at)) return iso;

  const diffMs = now.getTime() - at;
  if (diffMs < 0) return '刚刚';
  const minutes = Math.floor(diffMs / 60000);
  if (minutes < 1) return '刚刚';
  if (minutes < 60) return `${minutes} 分钟前`;

  const hours = Math.floor(minutes / 60);
  if (hours < 24) return `${hours} 小时前`;

  // 跨过一天后改用日历天差：今天 00:00 与目标日 00:00 之间的天数
  const startOfDay = (d: Date) => new Date(d.getFullYear(), d.getMonth(), d.getDate()).getTime();
  const dayDiff = Math.round((startOfDay(now) - startOfDay(new Date(at))) / 86400000);
  if (dayDiff <= 1) return '昨天';
  if (dayDiff < 7) return `${dayDiff} 天前`;

  // 超过一周：直接给日期，不做"多少周前"的换算
  const date = new Date(at);
  return `${date.getMonth() + 1} 月 ${date.getDate()} 日`;
}

/** 一天里的问候语：与用户所在时区一致，不额外换算 */
export function greeting(now: Date = new Date()): string {
  const hour = now.getHours();
  if (hour < 6) return '夜深了';
  if (hour < 12) return '早上好';
  if (hour < 14) return '中午好';
  if (hour < 18) return '下午好';
  return '晚上好';
}