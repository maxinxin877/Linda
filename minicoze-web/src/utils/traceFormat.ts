/**
 * 链路追踪页面的展示格式化工具。
 *
 * 后端出参的时间是 ISO-8601 带 +08:00 的字符串，耗时与 token 是整数毫秒/整数个数
 * （不是字符串，不要做 Number() 之外的猜测）。这里只负责把人看的东西整理成一致形态，
 * 不改变任何数值语义。
 */

/** 链路状态到展示文案与 antd Tag 颜色的映射 */
export interface StatusMeta {
  text: string;
  color: string;
}

const STATUS_META: Record<string, StatusMeta> = {
  RUNNING: { text: '运行中', color: 'processing' },
  SUCCEEDED: { text: '成功', color: 'success' },
  FAILED: { text: '失败', color: 'error' },
  ABORTED: { text: '已中断', color: 'warning' },
  TIMEOUT: { text: '超时', color: 'volcano' },
};

/** 未知状态原样展示，别硬塞成「未知」——后端加了新状态时至少能看到实际值 */
export function statusMeta(status?: string | null): StatusMeta {
  if (!status) return { text: '—', color: 'default' };
  return STATUS_META[status] ?? { text: status, color: 'default' };
}

/** 链路来源：取值是 WEB_UI / SDK_API，不是 WEB / API */
export function sourceText(source?: string | null): string {
  if (!source) return '—';
  if (source === 'WEB_UI') return '浏览器';
  if (source === 'SDK_API') return 'SDK / API';
  return source;
}

/**
 * 模型结束原因的展示文案。
 *
 * 只翻译已知取值，未知的**原样显示**——上层还在扩展取值时，
 * 硬编码成「未知」会把真实原因一起吞掉，排障时反而更难。
 */
export function finishReasonText(reason?: string | null): string {
  if (!reason) return '—';
  switch (reason) {
    case 'stop':
      return '正常结束';
    case 'length':
      return '达到输出上限被截断';
    case 'tool_limit':
      return '工具轮数触顶';
    default:
      return reason;
  }
}

/** 耗时：小于 1 秒用毫秒，否则用秒保留两位；null 表示未产出（进行中） */
export function formatDuration(ms?: number | null): string {
  if (ms == null) return '—';
  if (ms < 1000) return `${ms} ms`;
  return `${(ms / 1000).toFixed(2)} s`;
}

/** 整数计数 / token 数，加千分位；null 展示为破折号而不是 0 */
export function formatCount(n?: number | null): string {
  if (n == null) return '—';
  return n.toLocaleString('zh-CN');
}

/**
 * 时间展示：
 * 后端给的是 2026-11-06T20:27:38+08:00，直接切字符串避免时区二次换算，
 * 浏览器在别的时区也不会显示成另一个时间点（链路排查要的是服务端视角的时间）。
 */
export function formatDateTime(iso?: string | null): string {
  if (!iso) return '—';
  const m = /^(\d{4})-(\d{2})-(\d{2})T(\d{2}):(\d{2}):(\d{2})/.exec(iso);
  if (!m) return iso;
  return `${m[1]}-${m[2]}-${m[3]} ${m[4]}:${m[5]}:${m[6]}`;
}

/** 只要时分秒，时间线里用，避免每行都带日期显得吵 */
export function formatClock(iso?: string | null): string {
  if (!iso) return '—';
  const m = /T(\d{2}):(\d{2}):(\d{2})/.exec(iso);
  return m ? `${m[1]}:${m[2]}:${m[3]}` : iso;
}

/** 输入文本压缩成一行，用于列表列 */
export function oneLine(text?: string | null, max = 80): string {
  if (!text) return '—';
  const flat = text.replace(/\s+/g, ' ').trim();
  return flat.length > max ? `${flat.slice(0, max)}…` : flat;
}