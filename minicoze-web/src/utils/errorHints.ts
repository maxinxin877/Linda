/**
 * 模型域错误码 → 给用户的下一步动作。
 *
 * 为什么单独抽一个模块：这些码背后是「用户自己能解决」的问题
 * （欠费、Key 配错、被限流），只在气泡上显示一句话不够 ——
 * 用户需要知道点哪里去解决。同时 ApiDocPage 的对外文档也引用同一份定义，
 * 避免文档与实现各写一遍数字。
 *
 * 历史背景：2026-11-20 模型账号欠费，上游返回 HTTP 402 被统一兜成
 * 50000「服务内部错误」，用户完全看不出是余额问题，只能翻后端日志。
 * 那之后 402 拆成了独立业务码，这里负责把它翻译成动作。
 */

/** 模型账户额度不足（上游 402） */
export const MODEL_QUOTA_EXCEEDED = 50202;

/** 模型 API Key 无效或无权限（上游 401 / 403） */
export const MODEL_AUTH_FAILED = 50203;

/** 模型服务商限流（上游 429） */
export const MODEL_RATE_LIMITED = 50204;

export type ErrorHint = {
  /**
   * 是否值得引导用户去改配置。
   * - actionable：改配置或充值就能解决，给跳转入口
   * - retryable：等一会再试，不给入口
   * - generic：没有专门动作，只显示服务端文案
   */
  kind: 'actionable' | 'retryable' | 'generic';
  /** 动作按钮文案；仅 actionable 有 */
  actionLabel?: string;
  /** 跳转路径；仅 actionable 有 */
  actionTo?: string;
};

const HINTS: Record<number, ErrorHint> = {
  [MODEL_QUOTA_EXCEEDED]: {
    kind: 'actionable',
    actionLabel: '去模型管理充值或换 Key',
    actionTo: '/app/models'
  },
  [MODEL_AUTH_FAILED]: {
    kind: 'actionable',
    actionLabel: '检查模型配置',
    actionTo: '/app/models'
  },
  [MODEL_RATE_LIMITED]: {
    kind: 'retryable'
  }
};

/**
 * 取错误码对应的提示。
 *
 * 刻意只认这三个码：其余错误（50000 / 50201 / 50401 …）没有「用户能做的动作」，
 * 硬塞一个跳转会把人引到无关页面，比不给入口更差。
 */
export function errorHintFor(code?: number | null): ErrorHint | undefined {
  if (typeof code !== 'number') {
    return undefined;
  }
  return HINTS[code];
}