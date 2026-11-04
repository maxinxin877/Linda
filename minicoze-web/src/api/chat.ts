// minicoze-web/src/api/chat.ts
import type { ChatRequest } from '../types/api';
import { API_BASE_URL, http } from '../utils/request';

/**
 * SSE 流式接口地址：必须用 postSSE（fetch）调用，不经过 axios。
 *
 * 🔴 路径是 `/conversations/chat` 不是 `/chat/stream`：后端
 * `ChatController` 是 `@RequestMapping("/conversations")` + `@PostMapping("/chat")`，
 * 加上 context-path `/api` 后实际为 `POST /api/conversations/chat`。
 * 写成 `/chat/stream` 会 404——前端点「发送」直接失败。
 */
export const CHAT_STREAM_URL = `${API_BASE_URL}/conversations/chat`;

/** 停止生成：后端 `@PostMapping("/chat/stop")`，同理带 conversations 前缀 */
export const CHAT_STOP_URL = `${API_BASE_URL}/conversations/chat/stop`;

/**
 * 同步对话占位：POST /api/conversations/chat（单对象占位，本阶段 data 恒为 null）
 *
 * ⚠️ 该端点实际返回 SseEmitter（流式），不是普通 JSON。走 axios 拿不到流，
 * 真实对话请用 `CHAT_STREAM_URL` + postSSE。
 */
export const chat = (body: ChatRequest): Promise<null> =>
    http.post<null>('/conversations/chat', body);
