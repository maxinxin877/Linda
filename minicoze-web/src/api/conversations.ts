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
}

export interface ConversationMessagesPage {
  list: ConversationMessage[];
  nextCursor: string | null;
}

interface ConversationMessagesResponse {
  list?: ConversationMessage[];
  messages?: ConversationMessage[];
  nextCursor?: string | number | null;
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
        : String(response.nextCursor)
  };
}
