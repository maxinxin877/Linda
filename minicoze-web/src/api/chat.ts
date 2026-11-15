import type { ChatRequest } from '../types/api';
import { API_BASE_URL } from '../utils/request';
import { postSSE, type SseHandlers } from '../utils/sse';

/** SSE 流式对话接口 */
export const CHAT_STREAM_URL = `${API_BASE_URL}/conversations/chat`;

/** 停止生成接口 */
export const CHAT_STOP_URL = `${API_BASE_URL}/conversations/chat/stop`;

/**
 * 正式对话 SSE 接口。
 * 使用 fetch + ReadableStream，不使用 axios。
 */
export function streamChat(
  body: ChatRequest,
  handlers: SseHandlers,
  init?: RequestInit
): Promise<void> {
  return postSSE(CHAT_STREAM_URL, body, handlers, init);
}