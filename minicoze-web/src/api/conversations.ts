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

export interface ConversationAttachment {
  id: string;
  /** 文件 id，前端用它拼 `/upload/files/{fileId}/raw` 取图 */
  fileId: string;
  fileName: string;
  /** IMAGE 走图片渲染；DOCUMENT 走文件卡片 */
  kind: 'IMAGE' | 'DOCUMENT';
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
  /**
   * 本轮附件。
   *
   * 可空是刻意的：后端历史版本不下发这个字段，老数据拿不到时
   * 整块附件区不渲染，不能因此报错。
   */
  attachments?: ConversationAttachment[] | null;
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
}

interface ConversationMessagesResponse {
  list?: ConversationMessage[];
  messages?: ConversationMessage[];
  nextCursor?: string | number | null;
  summaryUntilSeq?: number | string | null;
}

export function getConversations(params: {
  page: number;
  size: number;
  agentId?: string;
}): Promise<ConversationListPage> {
  return http.get<ConversationListPage>('/conversations', { params });
}

export const archiveConversation = (conversationId: string, silent = false) =>
  http.post<void>(
    `/conversations/${encodeURIComponent(conversationId)}/archive`,
    undefined,
    { silent }
  );

/** 移入回收站。保留期内可用 restoreConversation 恢复 */
export const deleteConversationToRecycleBin = (conversationId: string) =>
  http.delete<void>(`/conversations/${encodeURIComponent(conversationId)}`);

/**
 * 彻底删除一条预览会话（物理删除，不进回收站）。
 *
 * 只用于 Agent 搭建页预览面板的「清空」：预览会话是临时数据，用户点清空的
 * 语义就是不要了。走回收站会让它们出现在用户的回收站列表里 ——
 * 回收站查询并不排除 is_preview。
 *
 * 幂等：会话不存在、不属于当前用户、或不是预览会话时，后端同样返回成功。
 */
export const purgePreviewConversation = (conversationId: string) =>
  http.delete<void>(`/conversations/${encodeURIComponent(conversationId)}/preview`);

export const restoreConversation = (conversationId: string, silent = false) =>
  http.post<void>(`/conversations/${encodeURIComponent(conversationId)}/restore`, undefined, {
    silent
  });

export const unarchiveConversation = (conversationId: string, silent = false) =>
  http.post<void>(
    `/conversations/${encodeURIComponent(conversationId)}/unarchive`,
    undefined,
    { silent }
  );

export const RECYCLE_BIN_LIST_PATH = '/conversations/recycle-bin';
export const ARCHIVED_LIST_PATH = '/conversations/archived';

export interface RecycleBinItem {
  id: string;
  agentId: string;
  title: string | null;
  deletedAt: string;
  deletedBy: string | null;
  remainingDays: number;
}

export interface RecycleBinPage {
  list: RecycleBinItem[];
  total: number;
  page: number;
  size: number;
  retentionDays: number;
}

export const getRecycleBin = (params: { page: number; size: number }) =>
  http.get<RecycleBinPage>(RECYCLE_BIN_LIST_PATH, { params, silent: true });

export const getArchivedConversations = (params: {
  agentId: string;
  page: number;
  size: number;
}) => http.get<ConversationListPage>(ARCHIVED_LIST_PATH, { params });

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
    summaryUntilSeq: toSeq(response.summaryUntilSeq)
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
