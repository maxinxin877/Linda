// minicoze-web/src/types/api.ts

/** 与后端 com.minicoze.server.common.Result 对齐的统一响应结构 */
export interface ApiResult<T = unknown> {
  code: number;
  message: string;
  data: T;
}

/** GET /api/health 的 data */
export interface HealthData {
  service: string;
  status: string;
}

/** 对话请求体占位（不实现真实业务） */
export interface ChatRequest {
  message: string;
  sessionId?: string;
}
