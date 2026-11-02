/** 与后端 com.minicoze.server.common.Result 对齐的统一响应结构 */
export interface ApiResult<T = unknown> {
  code: number;
  message: string;
  data: T;
  traceId?: string | null;
}

/** GET /api/health 的 data */
export interface HealthData {
  service: string;
  status: string;
}

/** POST /api/conversations/chat 的请求体 */
export interface ChatRequest {
  /** 已有会话 ID；首次对话时不传 */
  conversationId?: string;

  /** 要调用的 Agent ID */
  agentId: string;

  /** 用户输入内容 */
  content: string;

  /** 工作流变量；具体支持范围待核心 E 确认 */
  variables?: Record<string, unknown>;

  /** true 时使用 Agent 草稿配置，并让会话不出现在历史列表 */
  isPreview?: boolean;
}
