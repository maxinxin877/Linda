// minicoze-web/src/components/agentEval/formatDuration.ts

/**
 * 实验耗时。后端没给 duration 字段，只能用 startedAt 与 finishedAt 相减。
 *
 * 这两个串是 yyyy-MM-dd HH:mm:ss，不带时区后缀，直接 new Date(串) 在 Safari 上返回 Invalid Date，
 * 所以先把空格换成 T 再解析。算的是差值，机器时区怎么设都不影响结果。
 */
export function formatDuration(startedAt: string | null, finishedAt: string | null): string {
  if (!startedAt || !finishedAt) return '—';
  const start = new Date(startedAt.replace(' ', 'T')).getTime();
  const end = new Date(finishedAt.replace(' ', 'T')).getTime();
  if (Number.isNaN(start) || Number.isNaN(end) || end < start) return '—';

  const totalSeconds = Math.round((end - start) / 1000);
  if (totalSeconds < 60) return `${totalSeconds} 秒`;
  const minutes = Math.floor(totalSeconds / 60);
  const seconds = totalSeconds % 60;
  if (minutes < 60) return `${minutes} 分 ${seconds} 秒`;
  return `${Math.floor(minutes / 60)} 小时 ${minutes % 60} 分`;
}

/** 单条耗时，后端给的是毫秒 */
export function formatMs(value: number | null): string {
  if (value === null || value === undefined) return '—';
  return value < 1000 ? `${value} ms` : `${(value / 1000).toFixed(2)} s`;
}
