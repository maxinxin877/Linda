// minicoze-web/src/components/pluginEval/lastRunStore.ts
//
// 「最近一次批次」的本地记忆。
//
// 为什么需要这么个东西：后端没有批次历史接口（EvalController 里只有按 evalRunId 单查的
// GET /eval/runs/{id}，没有 GET /eval/datasets/{id}/runs）。批次号只存在于前端内存里的话，
// 跑完一刷新就永久找不回来了 —— 那是这页最容易踩的坑。
//
// 所以每个数据集在 localStorage 里记最后一次 evalRunId，同时同步到 URL 的 ?run= 参数。
// URL 优先：链接可以发给别人复现同一批；localStorage 只兜「直接进详情页」这一种进法。
//
// 这不是历史列表，界面上也只能写「最近一次批次」：换浏览器、清缓存、或者在同数据集上
// 又发起一批，都会把上一个批次号冲掉。要真正的批次列表得后端补接口。
const KEY_PREFIX = 'minicoze.pluginEval.lastRun.';

function storage(): Storage | null {
  try {
    return window.localStorage;
  } catch {
    // 隐私模式下读写 localStorage 会直接抛，不能因为记不住批次号就把页面弄崩
    return null;
  }
}

export function readLastRunId(datasetId: string): string | null {
  const store = storage();
  if (!store) return null;
  const value = store.getItem(KEY_PREFIX + datasetId);
  return value && value.trim() ? value : null;
}

export function writeLastRunId(datasetId: string, evalRunId: string): void {
  storage()?.setItem(KEY_PREFIX + datasetId, evalRunId);
}

export function clearLastRunId(datasetId: string): void {
  storage()?.removeItem(KEY_PREFIX + datasetId);
}
