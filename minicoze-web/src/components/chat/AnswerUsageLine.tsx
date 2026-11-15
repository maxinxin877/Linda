import { memo } from 'react';
import { formatCount } from '../../utils/traceFormat';

/**
 * 回答底部的链路统计行（模型 / 输入 / 输出 / 思考 / 合计 / 耗时）。
 *
 * 对话页与 Agent 预览面板**必须共用这一份**：两边原本各写一套，
 * 预览面板只显示「39.4s 25002 tokens」，而对话页显示完整的六项。
 * 同一个模型同一轮回答，两个界面给出的信息量不同，用户会以为哪里算错了。
 *
 * 几个刻意的取舍：
 * - 全为 0 或缺失时整行不渲染。user 消息、老数据、失败轮都没有统计，
 *   渲染成一片 0 比不显示更误导。
 * - 明确标「多轮累计」：promptTokens 是 llm_call_count 次调用的和，
 *   工具轮次多时会远大于单次数值。不标清楚，用户会以为配置没生效。
 * - 思考 token 为 0 时不显示，避免非推理模型上一片噪音。
 */
export type AnswerUsage = {
  model?: string | null;
  promptTokens?: number | null;
  completionTokens?: number | null;
  reasoningTokens?: number | null;
  totalTokens?: number | null;
  /** 本轮总耗时（毫秒）。字段名与 SSE done 帧的 durationMs 对齐 */
  durationMs?: number | null;
};

export const AnswerUsageLine = memo(({ usage }: { usage?: AnswerUsage | null }) => {
  if (!usage) return null;

  const hasToken =
    (usage.totalTokens ?? 0) > 0 ||
    (usage.promptTokens ?? 0) > 0 ||
    (usage.completionTokens ?? 0) > 0;
  if (!hasToken) return null;

  const parts: Array<{ key: string; label: string; value: string }> = [];
  if (usage.model) parts.push({ key: 'model', label: '模型', value: usage.model });
  if ((usage.promptTokens ?? 0) > 0) {
    parts.push({ key: 'prompt', label: '输入', value: formatCount(usage.promptTokens) });
  }
  if ((usage.completionTokens ?? 0) > 0) {
    parts.push({ key: 'completion', label: '输出', value: formatCount(usage.completionTokens) });
  }
  if ((usage.reasoningTokens ?? 0) > 0) {
    parts.push({ key: 'reasoning', label: '思考', value: formatCount(usage.reasoningTokens) });
  }
  if ((usage.totalTokens ?? 0) > 0) {
    parts.push({ key: 'total', label: '合计', value: formatCount(usage.totalTokens) });
  }
  if ((usage.durationMs ?? 0) > 0) {
    parts.push({ key: 'latency', label: '耗时', value: `${((usage.durationMs ?? 0) / 1000).toFixed(1)}s` });
  }

  if (parts.length === 0) return null;

  return (
    <div className="chat-answer__usage" aria-label="本轮链路统计">
      <span className="chat-answer__usage-note">多轮累计</span>
      {parts.map((part) => (
        <span key={part.key} className="chat-answer__usage-item">
          <span className="chat-answer__usage-label">{part.label}</span>
          <span className="chat-answer__usage-value">{part.value}</span>
        </span>
      ))}
    </div>
  );
});
