/** 对话消息 */
export interface Message {
  role: 'user' | 'assistant' | 'system';
  content: string;
}

/** 知识库引用 */
export interface Reference {
  index?: number;
  docName?: string | null;
  chunkId?: string | null;
  score?: number;
  snippet?: string | null;
}

/** 工具调用 */
export interface ToolCall {
  toolCallId?: string;
  toolName?: string | null;
  status?: string | null;
  resultPreview?: string | null;
  durationMs?: number;
}

/** 用量 */
export interface Usage {
  promptTokens?: number;
  completionTokens?: number;
  totalTokens?: number;
  ttftMs?: number;
  durationMs?: number;
}

/** 同步调用返回的 data 部分 */
export interface RunData {
  content: string;
  references: Reference[];
  toolCalls: ToolCall[];
  usage?: Usage;
  requestId?: string;
  agentId?: string;
}

/** 同步调用完整响应体 */
export interface RunResponse {
  code: number;
  message: string;
  data: RunData;
  traceId?: string;
}

/** 流式回调（所有方法可选，只实现关心的） */
export interface StreamHandler {
  onStart?(data: Record<string, unknown>): void;
  onToken?(data: Record<string, unknown>): void;
  onToolCall?(data: Record<string, unknown>): void;
  onToolResult?(data: Record<string, unknown>): void;
  onReference?(data: Record<string, unknown>): void;
  onDone?(data: Record<string, unknown>): void;
  onError?(data: Record<string, unknown>): void;
}

/** 调用失败异常 */
export class MinicozeError extends Error {
  readonly code?: number;
  readonly httpStatus?: number;
  readonly traceId?: string;

  constructor(message: string, opts: { code?: number; httpStatus?: number; traceId?: string } = {}) {
    super(message);
    this.code = opts.code;
    this.httpStatus = opts.httpStatus;
    this.traceId = opts.traceId;
  }
}
