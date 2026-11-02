import type { ChatRequest } from '../types/api';
import { API_BASE_URL, http } from '../utils/request';
import { postSSE, type SseHandlers } from '../utils/sse';

/**
 * 正式对话 SSE 接口。
 * 使用 fetch + ReadableStream，不使用 axios。
 */
/** SSE 流式对话接口 */
export const CHAT_STREAM_URL = `${API_BASE_URL}/conversations/chat`;

/** 调用核心 E 的 POST SSE 对话接口 */
export function streamChat(
  body: ChatRequest,
  handlers: SseHandlers,
  init?: RequestInit
): Promise<void> {
  return postSSE(CHAT_STREAM_URL, body, handlers, init);
}

/**
 * 同步对话占位接口。
 * 暂时保留，避免影响项目中可能存在的其他引用。
 */
export const chat = (body: ChatRequest): Promise<null> => http.post<null>('/chat', body);
