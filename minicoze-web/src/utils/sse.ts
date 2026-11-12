import { TRACE_ID_HEADER, generateTraceId } from './trace';
import {
  consumeSseStream as consumeSseStreamBytes,
  type SseRawFrame
} from './sseCore';

export type SseEventType =
  | 'start'
  | 'token'
  | 'tool_call'
  | 'tool_result'
  | 'reference'
  | 'done'
  | 'error';

export interface SseStartData {
  conversationId: string;
  userMessageId: string;
  assistantMessageId: string;
  assistantSeq: number;
  traceId: string;
}

export interface SseTokenData {
  text: string;
  reasoning?: true;
}

export interface SseToolCallData {
  toolCallId: string;
  toolName: string;
  arguments: Record<string, unknown>;
}

export interface SseToolResultData {
  toolCallId: string;
  toolName: string;
  status: 'SUCCESS' | 'FAILED';
  output: unknown;
  error: string | null;
  durationMs: number;
}

export interface SseReferenceData {
  chunkId: string;
  documentName: string | null;
  score: number | null;
  /**
   * 产出这批引用的工具调用 id。预检索（模型尚未调用工具）时不带。
   *
   * 此前没有这个字段，前端只能靠「挂到最后一个知识库工具」猜归属——
   * 只要历史里有多条引用就会挂错卡片。
   */
  toolCallId?: string;
  /** `tool` = 工具调用产生，`prefetch` = 系统预检索产生 */
  source?: 'tool' | 'prefetch';
}

export interface SseDoneData {
  model: string | null;
  modelId: number | string | null;
  tokenUsage: string | null;
  durationMs: number;
  ttftMs: number;
  promptTokens: number;
  completionTokens: number;
  totalTokens: number;
  reasoningTokens: number;
  llmCallCount: number;
  toolCallCount: number;
  referenceCount: number;
  finishReason: string;
  degraded: boolean;
  /**
   * 输出是否被 max_tokens 截断（finish_reason=length）。
   * 推理模型会把思考也算进预算，截断时正文可能一个字都没有。
   */
  truncated: boolean;
  /** 正文是否为空。为 true 时不能只渲染一个空气泡，必须给提示。 */
  emptyBody: boolean;
}

export interface SseEnvelope<T = unknown> {
  code: number;
  message: string;
  data: {
    type: SseEventType;
    data: T | null;
  };
  traceId?: string | null;
}

export interface SseHandlers {
  onStart?: (data: SseStartData) => void;
  onToken?: (data: SseTokenData) => void;
  onToolCall?: (data: SseToolCallData) => void;
  onToolResult?: (data: SseToolResultData) => void;
  onReference?: (data: SseReferenceData) => void;
  onDone?: (data: SseDoneData) => void;
  onError?: (error: ChatStreamError, payload?: unknown) => void;
}

export class ChatStreamError extends Error {
  readonly code?: number;
  readonly traceId?: string;

  constructor(message: string, code?: number, traceId?: string) {
    super(message);
    this.name = 'ChatStreamError';
    this.code = code;
    this.traceId = traceId;
  }
}

interface StreamOptions {
  signal?: AbortSignal;
}

function asRecord(value: unknown, label: string): Record<string, unknown> {
  if (value === null || typeof value !== 'object' || Array.isArray(value)) {
    throw new ChatStreamError(`${label} 必须是 JSON 对象`);
  }

  return value as Record<string, unknown>;
}

function requireString(value: unknown, label: string, nullable = false): string | null {
  if (nullable && value === null) return null;
  if (typeof value !== 'string') {
    throw new ChatStreamError(`${label} 必须是字符串`);
  }
  return value;
}

function requireNumber(value: unknown, label: string): number {
  if (typeof value !== 'number' || !Number.isFinite(value)) {
    throw new ChatStreamError(`${label} 必须是有效数字`);
  }
  return value;
}

function parseStart(data: Record<string, unknown>): SseStartData {
  return {
    conversationId: requireString(data.conversationId, 'start.conversationId')!,
    userMessageId: requireString(data.userMessageId, 'start.userMessageId')!,
    assistantMessageId: requireString(
      data.assistantMessageId ?? data.messageId,
      'start.assistantMessageId'
    )!,
    assistantSeq: requireNumber(data.assistantSeq ?? data.seq, 'start.assistantSeq'),
    traceId: requireString(data.traceId, 'start.traceId')!
  };
}

function parseToken(data: Record<string, unknown>): SseTokenData {
  const token: SseTokenData = {
    text: requireString(data.text ?? data.delta, 'token.text')!
  };

  if (data.reasoning === true) {
    token.reasoning = true;
  } else if (data.reasoning !== undefined && data.reasoning !== false) {
    throw new ChatStreamError('token.reasoning 必须是布尔值');
  }

  return token;
}

function parseToolCall(data: Record<string, unknown>): SseToolCallData {
  return {
    toolCallId: requireString(data.toolCallId, 'tool_call.toolCallId')!,
    toolName: requireString(data.toolName, 'tool_call.toolName')!,
    arguments: asRecord(data.arguments, 'tool_call.arguments')
  };
}

function parseToolResult(data: Record<string, unknown>): SseToolResultData {
  if (data.status !== 'SUCCESS' && data.status !== 'FAILED') {
    throw new ChatStreamError('tool_result.status 必须是 SUCCESS 或 FAILED');
  }

  if (data.error !== null && typeof data.error !== 'string') {
    throw new ChatStreamError('tool_result.error 必须是字符串或 null');
  }

  return {
    toolCallId: requireString(data.toolCallId, 'tool_result.toolCallId')!,
    toolName: requireString(data.toolName, 'tool_result.toolName')!,
    status: data.status,
    output: data.output,
    error: data.error,
    durationMs: requireNumber(data.durationMs, 'tool_result.durationMs')
  };
}

function parseReference(data: Record<string, unknown>): SseReferenceData {
  const parsed: SseReferenceData = {
    chunkId: requireString(data.chunkId, 'reference.chunkId')!,
    documentName: requireString(data.documentName, 'reference.documentName', true),
    score: data.score === null ? null : requireNumber(data.score, 'reference.score')
  };

  // 归属字段是可选的（老版本 Python 不下发），缺失时不写进对象，
  // 让前端走「按最后一个知识库工具」的老兜底逻辑
  if (typeof data.toolCallId === 'string' && data.toolCallId) {
    parsed.toolCallId = data.toolCallId;
  }
  if (data.source === 'tool' || data.source === 'prefetch') {
    parsed.source = data.source;
  }
  return parsed;
}

function parseDone(data: Record<string, unknown>): SseDoneData {
  const modelId =
    data.modelId === null || typeof data.modelId === 'number' || typeof data.modelId === 'string'
      ? data.modelId
      : undefined;

  if (modelId === undefined) {
    throw new ChatStreamError('done.modelId 必须是数字、字符串或 null');
  }

  /*
    统计字段一律宽容解析（缺失按 0 处理），只有 modelId 与 finishReason 强校验。
    理由：done 帧到达时正文已经完整渲染完了，此时因为一个统计字段缺失就抛
    ChatStreamError，会让这条已成功的回答被整条标成 error（调用方在 onError
    里把气泡置为失败）——用户看到的是"回答正常显示，但底下报红"。
    统计字段只影响链路信息展示，不该有否决一轮回答的权力。
  */
  return {
    model: optionalString(data.model),
    modelId,
    tokenUsage: optionalString(data.tokenUsage),
    durationMs: numberOrZero(data.durationMs),
    ttftMs: numberOrZero(data.ttftMs),
    promptTokens: numberOrZero(data.promptTokens),
    completionTokens: numberOrZero(data.completionTokens),
    totalTokens: numberOrZero(data.totalTokens),
    reasoningTokens: numberOrZero(data.reasoningTokens),
    llmCallCount: numberOrZero(data.llmCallCount),
    toolCallCount: numberOrZero(data.toolCallCount),
    referenceCount: numberOrZero(data.referenceCount),
    finishReason: requireString(data.finishReason, 'done.finishReason')!,
    degraded: data.degraded === true,
    // 宽容解析：老版本 Python 不下发这两个字段，缺失时按 false 处理，
    // 不能让「升级前端、后端没跟着升」的窗口期直接抛错。
    truncated: data.truncated === true,
    emptyBody: data.emptyBody === true
  };
}

/** 字符串或 null；缺失/类型不符返回 null（仅用于展示字段） */
function optionalString(value: unknown): string | null {
  return typeof value === 'string' ? value : null;
}

/** 数字或 0；缺失/类型不符返回 0（统计字段缺失不该让已完成的回答变成错误） */
function numberOrZero(value: unknown): number {
  if (typeof value === 'number' && Number.isFinite(value)) return value;
  if (typeof value === 'string' && value.trim() !== '') {
    const parsed = Number(value);
    if (Number.isFinite(parsed)) return parsed;
  }
  return 0;
}

export function dispatchSseEnvelope(envelope: SseEnvelope, handlers: SseHandlers): boolean {
  if (!Number.isInteger(envelope.code) || typeof envelope.message !== 'string') {
    throw new ChatStreamError('SSE 外层必须包含数字 code 和字符串 message');
  }

  if (envelope.code !== 0) {
    handlers.onError?.(
      new ChatStreamError(
        envelope.message || `SSE 请求失败（code=${envelope.code}）`,
        envelope.code
      ),
      envelope
    );
    return true;
  }

  const type = envelope.data?.type;
  const payload = envelope.data?.data;

  if (type === 'error') {
    handlers.onError?.(
      new ChatStreamError(envelope.message || '服务端返回 SSE error 事件', envelope.code),
      envelope
    );
    return true;
  }

  const record = asRecord(payload, `${String(type)}.data`);

  switch (type) {
    case 'start':
      handlers.onStart?.(parseStart(record));
      return false;
    case 'token':
      handlers.onToken?.(parseToken(record));
      return false;
    case 'tool_call':
      handlers.onToolCall?.(parseToolCall(record));
      return false;
    case 'tool_result':
      handlers.onToolResult?.(parseToolResult(record));
      return false;
    case 'reference':
      handlers.onReference?.(parseReference(record));
      return false;
    case 'done':
      handlers.onDone?.(parseDone(record));
      return true;
    default:
      throw new ChatStreamError(`未知 SSE 事件类型：${String(type)}`);
  }
}

function parseEnvelope(frame: SseRawFrame, handlers: SseHandlers): boolean {
  let parsed: unknown;

  try {
    parsed = JSON.parse(frame.data);
  } catch {
    throw new ChatStreamError(`SSE 事件 ${frame.event} 的 data 不是合法 JSON`);
  }

  const envelope = asRecord(parsed, `SSE 事件 ${frame.event}`) as unknown as SseEnvelope;

  if (!Number.isInteger(envelope.code) || typeof envelope.message !== 'string') {
    throw new ChatStreamError('SSE 外层必须包含数字 code 和字符串 message');
  }

  const traceId = typeof envelope.traceId === 'string' ? envelope.traceId : undefined;

  // 错误帧的 data 允许为 null：先用外层 code/message 报错，避免解析 data 时掩盖真实原因
  if (envelope.code !== 0) {
    handlers.onError?.(
      new ChatStreamError(
        envelope.message || `SSE 请求失败（code=${envelope.code}）`,
        envelope.code,
        traceId
      ),
      envelope
    );
    return true;
  }

  if (frame.event === 'error') {
    handlers.onError?.(
      new ChatStreamError(envelope.message || '服务端返回 SSE error 事件', envelope.code, traceId),
      envelope
    );
    return true;
  }

  const payload = asRecord(envelope.data, 'SSE 内层 data');
  // 兼容 data 内含 {type,data} 的包装格式，以及 data 直接为事件载荷的格式
  const wrapped = typeof payload.type === 'string';
  const type = (wrapped ? payload.type : frame.event) as SseEventType;

  if (frame.event !== 'message' && frame.event !== type) {
    throw new ChatStreamError(`SSE event=${frame.event} 与内层 type=${type} 不一致`);
  }

  return dispatchSseEnvelope(
    {
      code: envelope.code,
      message: envelope.message,
      data: {
        type,
        data: wrapped ? payload.data : payload
      }
    },
    handlers
  );
}

function abortError(): DOMException {
  return new DOMException('请求已取消', 'AbortError');
}

export async function consumeSSEStream(
  stream: ReadableStream<Uint8Array>,
  handlers: SseHandlers,
  options: StreamOptions = {}
): Promise<void> {
  // 字节层（分帧 / 解码 / 取消）交给 sseCore，这里只剩本域的协议语义。
  await consumeSseStreamBytes(stream, {
    signal: options.signal,
    makeAbortError: abortError,
    onFrame: (frame) => parseEnvelope(frame, handlers)
  });
}

async function readHttpError(response: Response): Promise<ChatStreamError> {
  const text = (await response.text()).trim();

  if (text) {
    try {
      const body = asRecord(JSON.parse(text), 'HTTP 错误响应');
      const message =
        typeof body.message === 'string' ? body.message : `SSE 请求失败：HTTP ${response.status}`;
      const code = typeof body.code === 'number' ? body.code : undefined;
      const traceId = typeof body.traceId === 'string' ? body.traceId : undefined;
      return new ChatStreamError(message, code, traceId);
    } catch {
      // 非 JSON 错误正文只保留 HTTP 状态。
    }
  }

  return new ChatStreamError(`SSE 请求失败：HTTP ${response.status}`);
}

export async function postSSE(
  url: string,
  body: unknown,
  handlers: SseHandlers,
  init?: RequestInit
): Promise<void> {
  try {
    const { headers, ...rest } = init ?? {};
    const requestHeaders = new Headers(headers);

    if (!requestHeaders.has(TRACE_ID_HEADER)) {
      requestHeaders.set(TRACE_ID_HEADER, generateTraceId());
    }

    if (!requestHeaders.has('Content-Type')) {
      requestHeaders.set('Content-Type', 'application/json');
    }
    if (!requestHeaders.has('Accept')) {
      requestHeaders.set('Accept', 'text/event-stream');
    }

    const response = await fetch(url, {
      ...rest,
      method: 'POST',
      credentials: rest.credentials ?? 'include',
      headers: requestHeaders,
      body: JSON.stringify(body ?? {})
    });

    if (!response.ok) {
      throw await readHttpError(response);
    }

    if (!response.body || !response.headers.get('content-type')?.includes('text/event-stream')) {
      throw await readHttpError(response);
    }

    await consumeSSEStream(response.body, handlers, {
      signal: rest.signal ?? undefined
    });
  } catch (error) {
    if (error instanceof Error && error.name === 'AbortError') return;

    handlers.onError?.(
      error instanceof ChatStreamError
        ? error
        : new ChatStreamError(error instanceof Error ? error.message : String(error))
    );
  }
}
