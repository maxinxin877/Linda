// minicoze-web/src/components/agentEval/evalStatus.ts
import type { ExperimentStatus, ItemStatus } from '../../types/agentEval';

export const EXPERIMENT_TEXT: Record<ExperimentStatus, string> = {
  queued: '排队中',
  running: '执行中',
  succeeded: '已完成',
  partial: '部分完成',
  failed: '失败'
};

// partial 是「部分条目失败、其余有分」，报告照样能看，所以给橙色而不是红色
export const EXPERIMENT_COLOR: Record<ExperimentStatus, string> = {
  queued: 'default',
  running: 'processing',
  succeeded: 'success',
  partial: 'warning',
  failed: 'error'
};

export const ITEM_TEXT: Record<ItemStatus, string> = {
  scored: '已出分',
  failed: '执行失败'
};

export const ITEM_COLOR: Record<ItemStatus, string> = {
  scored: 'success',
  failed: 'error'
};

/** queued / running 之外就是终态，轮询到这里该停 */
export function isTerminal(status: ExperimentStatus): boolean {
  return status !== 'queued' && status !== 'running';
}
