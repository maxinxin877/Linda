import { http } from '../utils/request';

export interface ConversationSummary {
  id: string;
  agentId: string;
  title: string;
  updatedAt: string;
}

export interface ConversationListPage {
  list: ConversationSummary[];
  total: number;
  page: number;
  size: number;
}

export interface ConversationToolCall {
  toolCallId: string;
  toolName: string;
  arguments?: Record<string, unknown> | null;
  status?: 'SUCCESS' | 'FAILED';
  output?: unknown;
  error?: string | null;
  durationMs?: number;
}

export interface ConversationReference {
  chunkId: string;
  documentName: string | null;
  score: number | null;
}

export interface ConversationTokenUsage {
  promptTokens: number | null;
  completionTokens: number | null;
  reasoningTokens: number | null;
  totalTokens: number | null;
}

export interface ConversationMessage {
  id: string;
  seq: number;
  role: 'USER' | 'ASSISTANT';
  content: string;
  reasoning?: string | null;
  status?: string | null;
  toolCalls?: ConversationToolCall[] | null;
  references?: ConversationReference[] | null;
  errorMessage?: string | null;
  /** 本轮模型名；user 消息为 null */
  model?: string | null;
  latencyMs?: number | null;
  ttftMs?: number | null;
  /**
   * 多轮累计的 token 明细；user 消息或老数据为 null。
   *
   * 后端历史版本没透出这个字段，所以这里必须是可选的 —— 拿不到就整行不渲染，
   * 不能因此报错或显示成 0。
   */
  tokenUsage?: ConversationTokenUsage | null;
}

export interface ConversationMessagesPage {
  list: ConversationMessage[];
  nextCursor: string | null;
  /**
   * 上下文已压缩到的 seq（含）。null 表示该会话从未压缩。
   *
   * 前端据此在消息列表中间插入一条「此前内容已压缩」的分隔标记。
   * 后端刻意不把它落成一条 message —— 那会占用 seq 并干扰轮数计算。
   */
  summaryUntilSeq: number | null;
  /** 压缩摘要正文，供分隔标记展开查看；未压缩时为 null */
  summaryContent?: string | null;
}

interface ConversationMessagesResponse {
  list?: ConversationMessage[];
  messages?: ConversationMessage[];
  nextCursor?: string | number | null;
  summaryUntilSeq?: number | string | null;
  summaryContent?: string | null;
}

export function getConversations(params: {
  page: number;
  size: number;
  agentId?: string;
}): Promise<ConversationListPage> {
  return http.get<ConversationListPage>('/conversations', { params });
}

export const archiveConversation = (conversationId: string) =>
  http.post<void>(`/conversations/${encodeURIComponent(conversationId)}/archive`);

/** 移入回收站。保留期内可用 restoreConversation 恢复 */
export const deleteConversationToRecycleBin = (conversationId: string) =>
  http.delete<void>(`/conversations/${encodeURIComponent(conversationId)}`);

export const restoreConversation = (conversationId: string) =>
  http.post<void>(`/conversations/${encodeURIComponent(conversationId)}/restore`);

export interface RecycleBinItem {
  id: string;
  agentId: string;
  title: string | null;
  deletedAt: string;
  deletedBy: string | null;
  /** 剩余可恢复天数；0 表示已到期，下次清理会删除 */
  remainingDays: number;
}

export interface RecycleBinPage {
  list: RecycleBinItem[];
  total: number;
  page: number;
  size: number;
  /** 保留期天数，用于「删除后 N 天内可恢复」文案 */
  retentionDays: number;
}

export const getRecycleBin = (params: { page: number; size: number }) =>
  http.get<RecycleBinPage>('/conversations/recycle-bin', { params });

export async function getConversationMessages(
  conversationId: string,
  params: { limit: number; cursor?: string }
): Promise<ConversationMessagesPage> {
  const response = await http.get<ConversationMessagesResponse>(
    `/conversations/${encodeURIComponent(conversationId)}/messages`,
    { params }
  );

  return {
    list: response.list ?? response.messages ?? [],
    nextCursor:
      response.nextCursor === null || response.nextCursor === undefined
        ? null
        : String(response.nextCursor),
    // 宽容解析：后端可能是数字或字符串（BIGINT 出参习惯转字符串），
    // 拿不到就不显示压缩标记，不能让整页历史加载失败
    summaryUntilSeq: toSeq(response.summaryUntilSeq),
    // 摘要是可选的展示增强，老版本后端不下发该字段，缺失时按 null 处理
    summaryContent:
      typeof response.summaryContent === 'string' && response.summaryContent.trim()
        ? response.summaryContent
        : null
  };
}

/** seq 类字段的统一解析：数字/数字字符串都认，其余按 null */
function toSeq(value: unknown): number | null {
  if (typeof value === 'number' && Number.isFinite(value)) return value;
  if (typeof value === 'string' && value.trim() !== '') {
    const parsed = Number(value);
    if (Number.isFinite(parsed)) return parsed;
  }
  return null;
}
