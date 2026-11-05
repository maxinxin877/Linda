// minicoze-web/src/api/agent.ts
// 核心 D 对外 Agent 接口（API Key 域）的类型与地址构造。
//
// ⚠️ 鉴权与 JWT 域不同：这里必须带 `Authorization: Bearer sk-xxx`，
//    Cookie 里的登录态对 /v1/agents/** 无效（OpenApiSecurityConfig 用路径前缀区分域）。
import { API_BASE_URL, http } from '../utils/request';

export interface AgentMessage {
  role: 'system' | 'user' | 'assistant';
  content: string;
}

export interface AgentReference {
  index: number;
  docName: string | null;
  chunkId: string | null;
  score: number;
  snippet: string | null;
}

export interface AgentToolCall {
  toolCallId: string;
  toolName: string | null;
  status: string | null;
  resultPreview: string | null;
  durationMs: number | null;
}

export interface AgentUsage {
  promptTokens: number;
  completionTokens: number;
  totalTokens: number;
  ttftMs: number;
  durationMs: number;
}

/** /run 的 data，字段与架构文档 §12 验收项一一对应 */
export interface AgentRunData {
  messageId: string | null;
  agentId: string;
  content: string;
  references: AgentReference[];
  toolCalls: AgentToolCall[];
  usage: AgentUsage | null;
  requestId: string;
}

/** 服务端 normalize() 的同一口径，提前拦一次可以省一次往返 */
export const MAX_MESSAGES = 50;
export const MAX_CONTENT_CHARS = 32000;

/** 流式地址：POST，SSE 响应 */
export const agentStreamUrl = (agentId: string): string =>
  `${API_BASE_URL}/v1/agents/${encodeURIComponent(agentId)}/stream`;

/** 同步地址：POST，一次性 JSON */
export const agentRunUrl = (agentId: string): string =>
  `${API_BASE_URL}/v1/agents/${encodeURIComponent(agentId)}/run`;

/** 同步调用：服务端内部仍以流执行，只是聚合成 JSON 返回 */
export const runAgent = (
  agentId: string,
  messages: AgentMessage[],
  apiKey: string
): Promise<AgentRunData> =>
  http.post<AgentRunData>(
    `/v1/agents/${encodeURIComponent(agentId)}/run`,
    { messages },
    { headers: { Authorization: `Bearer ${apiKey}` }, timeout: 70000 }
  );
