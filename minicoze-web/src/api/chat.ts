// minicoze-web/src/api/chat.ts
import type { ChatRequest } from '../types/api';
import { API_BASE_URL, http } from '../utils/request';

/** SSE 流式接口地址：必须用 postSSE（fetch）调用，不经过 axios */
export const CHAT_STREAM_URL = `${API_BASE_URL}/chat/stream`;

/** 同步对话占位：POST /api/chat（单对象占位，本阶段 data 恒为 null） */
export const chat = (body: ChatRequest): Promise<null> => http.post<null>('/chat', body);
