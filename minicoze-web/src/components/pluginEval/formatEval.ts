// minicoze-web/src/components/pluginEval/formatEval.ts
//
// 评测域的展示换算，纯函数、不 import antd 组件。
// 耗时与计数直接复用 utils/traceFormat 里的 formatDuration / formatCount，不再抄第二份。
import type { EvalCaseResult, EvalRun, EvalStatus } from '../../types/pluginEval';

export interface EvalTagMeta {
  text: string;
  color: string;
}

/**
 * 等宽字体栈，与 index.css 里代码块用的那一套保持一致。
 * 写成常量而不是 var(--font-mono)：全项目没有定义过这个变量，那样写等于静默退回浏览器默认等宽体。
 */
export const MONO_FONT = "'JetBrains Mono', 'SFMono-Regular', Consolas, monospace";

/**
 * 批次状态。
 *
 * 口径必须先说清：后端的批次终态只有 success / failed 两种，判据是「有没有跑出过结果」
 * （EvalServiceImpl:452，passed+failed==0 才算 failed）。
 * 所以 status='success' **不等于这批用例都过了**，一条断言都没过也是 success，
 * 好坏只看 passRate。这里刻意把 success 渲染成「已完成」而不是「成功」，就是为了不让人读错。
 */
export function runStatusMeta(status: EvalStatus): EvalTagMeta {
  switch (status) {
    case 'running':
      return { text: '执行中', color: 'processing' };
    case 'success':
      return { text: '已完成', color: 'blue' };
    case 'failed':
      return { text: '未产出结果', color: 'error' };
    default:
      return { text: status, color: 'default' };
  }
}

/**
 * 单条用例结果。
 *
 * 这里分两列显示而不是合成一列：status 是「这次工具调用本身通没通」，
 * passed 是「这条用例配的所有断言全不全过」。两者会不一致，而且不一致才有意义 ——
 * 比如 status=success + passed=false 是「工具正常返回，但内容不是我要的」，
 * status=failed + passed=true 是「工具被入参校验挡下了，这正是我要的」（靠 errorContains 断言）。
 * 合成一列这两种情况就都看不见了。
 */
export function caseStatusMeta(status: EvalStatus): EvalTagMeta {
  switch (status) {
    case 'success':
      return { text: '调用成功', color: 'success' };
    case 'failed':
      return { text: '调用失败', color: 'error' };
    case 'skipped':
      return { text: '未执行', color: 'default' };
    case 'running':
      return { text: '执行中', color: 'processing' };
    default:
      return { text: status, color: 'default' };
  }
}

export function verdictMeta(passed: boolean, status: EvalStatus): EvalTagMeta {
  if (status === 'skipped') return { text: '未判定', color: 'default' };
  return passed ? { text: '通过', color: 'success' } : { text: '不通过', color: 'error' };
}

/** 后端给的是 0~1 的四位小数（EvalServiceImpl:643），这里只负责变百分数，不再自己除一遍 */
export function formatPassRate(rate: number): string {
  if (!Number.isFinite(rate)) return '—';
  return `${(rate * 100).toFixed(1)}%`;
}

/** 通过率配色。done==0 时后端返回 0，那种情况调用方应该显示破折号而不是 0.0% */
export function passRateColor(rate: number): string {
  if (rate >= 0.999) return '#52c41a';
  if (rate >= 0.8) return '#faad14';
  return '#ff4d4f';
}

/**
 * 「环境原因失败」的特征串。
 *
 * 为什么要单独标出来：docs/68 §9 已经写明这台机器没有任何可用的搜索密钥，Python 服务也是
 * 手工起、不常驻的进程。这两类失败既不是工具坏了也不是断言写错，但后端算的通过率
 * **不剔除它们**（分母在 Java 侧，前端改不了）。不标出来的话，通过率会长期停在一个
 * 没人信的假数字上，然后没人再看这个页面。
 *
 * 只能算启发式，而且命中率受后端限制：11-22 实链路跑批（批次 2124504976936964098）确认，
 * 真正的失败原因只写进 plugin_invocation.error_summary，GET /eval/runs/{id}/results
 * 只带断言明细。所以这三条特征串只有被 errorContains 断言抄进 detail 时才可能在这里读到，
 * 见下面 failureCauseText 那条兜底提示。
 * - "Java调Python失败" 已在 PluginServiceImpl.invokeTool 的兜底 catch 里核实；
 * - "Tool not found" 是 Python 侧 404 的原文，工具没在 Python 注册、
 *   以及 Java 用裸 toolCode 拼转发 URL（PluginServiceImpl:343）都会走到这一条；
 * - 缺密钥那句由 Python 侧工具自己返回，仓库里没有那份源码，按既有实测文案匹配。
 */
const ENV_FAILURE_SIGNATURES: Array<{ match: string; label: string; advice: string }> = [
  {
    match: 'Java调Python失败',
    label: 'Python 执行器不可达',
    advice: '先确认 8000 端口上的 uvicorn 起着'
  },
  {
    match: 'Connection refused',
    label: 'Python 执行器不可达',
    advice: '把 minicoze-ai 的 uvicorn 起起来再重跑这批'
  },
  {
    match: 'Tool not found',
    label: '该工具在执行器侧没有实现',
    advice: 'Python 只注册了内置工具；自建工具即使用例配得对，也一样拿不到结果'
  },
  {
    match: '未配置密钥',
    label: '缺少外部服务密钥',
    advice: '这条不是工具坏了，是没有可用的第三方凭据'
  }
];

/** 后端把实际输出截到 200 字拼在这几个断言的 detail 末尾，这是唯一能读到「返回值长什么样」的通道 */
const OUTPUT_PREVIEW = /实际输出：([\s\S]*)/;

/**
 * 一条调用失败的结果里，能不能读到失败原因。读不到时返回一句明说这件事的话。
 *
 * 11-22 实链路验证（批次 2124504976936964098，echo_text 三条用例）：工具侧 404 之后，
 * 结果接口给的只有「输出不含「ping」，实际输出：」这种**后面是空**的句子，和一句
 * 「状态不符：期望 success，实际 failed」。原因（`Tool not found`）只落在
 * plugin_invocation.error_summary 里，EvalCaseResultVO 没带出来。
 * 于是界面会出现「调用失败 / 不通过」两行红字却一个字原因都没有的行 —— 那最容易被读成
 * 评测功能坏了。宁可多写一句「原因不在这个接口里」，也不要留白让人猜。
 */
export function failureCauseText(result: EvalCaseResult): string | null {
  if (result.status !== 'failed' || result.passed) return null;
  const readable = result.scores.some((score) => {
    // errorContains 命中时，后端会把命中的那段错误文本写在 detail 里，那就是原因
    if (score.rule === 'errorContains') return true;
    const match = OUTPUT_PREVIEW.exec(score.detail);
    return Boolean(match && match[1].trim());
  });
  if (readable) return null;
  return '这次调用没有返回内容，原因也不在这个接口里：后端只把失败原因写进插件调用流水，逐条结果只带断言明细';
}

/** 从一条结果里判是不是环境原因。命中就返回标签与建议，没命中返回 null */
export function detectEnvFailure(result: EvalCaseResult): { label: string; advice: string } | null {
  if (result.status !== 'failed' || result.passed) return null;
  const haystack = [result.errorMessage ?? '', ...result.scores.map((score) => score.detail)].join('\n');
  const hit = ENV_FAILURE_SIGNATURES.find((sig) => haystack.includes(sig.match));
  return hit ? { label: hit.label, advice: hit.advice } : null;
}

/** 一批结果里有多少条是环境原因，页顶横幅用 */
export function countEnvFailures(results: EvalCaseResult[]): number {
  return results.filter((result) => detectEnvFailure(result) !== null).length;
}

/** tags 在后端是**一个逗号分隔字符串**（库里列宽 200），不是数组，这里负责来回翻译 */
export function tagsToString(tags: string[] | null | undefined): string | undefined {
  if (!tags) return undefined;
  const cleaned = tags.map((tag) => tag.trim()).filter(Boolean);
  return cleaned.length ? cleaned.join(',') : undefined;
}

export function parseTags(tags: string | null): string[] {
  if (!tags) return [];
  return tags
    .split(',')
    .map((tag) => tag.trim())
    .filter(Boolean);
}

/** 结果表的一行摘要：断言几过几挂，挂了点名是哪几条 */
export function scoreSummary(result: EvalCaseResult): string {
  const failed = result.scores.filter((score) => !score.passed);
  if (!result.scores.length) return '没有断言明细';
  if (!failed.length) return `${result.scores.length} 条断言全部通过`;
  return `${failed.length}/${result.scores.length} 条断言未通过：${failed.map((s) => s.rule).join('、')}`;
}

/** 进度条的分子：running 期间批次计数全是 0，只能数已落库的结果行 */
export function doneCount(run: EvalRun, results: EvalCaseResult[]): number {
  if (run.status !== 'running') return run.passed + run.failed + run.skipped;
  return results.length;
}
