import type { AnswerUsage } from './AnswerUsageLine';

/** 预览面板内一条工具调用的完整生命周期 */
export interface PreviewToolCall {
  toolCallId: string;
  toolName: string;
  arguments: Record<string, unknown>;
  status: 'RUNNING' | 'SUCCESS' | 'FAILED';
  output?: unknown;
  error?: string | null;
  durationMs?: number;
  /**
   * 属于这次调用的知识库命中片段。
   *
   * SSE 的 reference 帧不带 toolCallId，所以要按到达顺序挂到最近一次知识库检索上；
   * 挂不上工具调用的会成为「孤儿引用」，在气泡底层单独展示，不会丢。
   */
  references?: PreviewReference[];
}

/** 知识库命中的片段 */
export interface PreviewReference {
  chunkId: string;
  documentName: string | null;
  score: number | null;
}

export type PreviewMessageStatus = 'streaming' | 'completed' | 'error';

/** 知识库检索在 SSE 里可能以中英两种工具名出现，判定集中在这里 */
export function isKnowledgeTool(toolName: string): boolean {
  return toolName === 'knowledge_search' || toolName === '知识库检索';
}

export interface PreviewMessage {
  role: 'user' | 'assistant';
  content: string;
  /** 思维链：走同一个 token 事件，靠 reasoning 标记区分 */
  reasoning?: string;
  toolCalls?: PreviewToolCall[];
  references?: PreviewReference[];
  status?: PreviewMessageStatus;
  /**
   * 一轮结束后的用量统计。
   *
   * 字段与对话页的 AnswerUsageLine 共用同一份（见 AnswerUsage），
   * 两处渲染同一个组件，避免「预览只给耗时+tokens、对话页给六项」的信息量差异。
   */
  usage?: AnswerUsage;
  /** 历史消息里带的失败原因（后端只对 FAILED 消息下发） */
  errorMessage?: string;
}
