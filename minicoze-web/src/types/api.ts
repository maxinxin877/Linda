// minicoze-web/src/types/api.ts

/** 涓庡悗绔?com.minicoze.server.common.Result 瀵归綈鐨勭粺涓€鍝嶅簲缁撴瀯 */
export interface ApiResult<T = unknown> {
  code: number;
  message: string;
  data: T;
}

/** GET /api/health 鐨?data */
export interface HealthData {
  service: string;
  status: string;
}

/** 瀵硅瘽璇锋眰浣撳崰浣嶏紙涓嶅疄鐜扮湡瀹炰笟鍔★級 */
export interface ChatRequest {
  conversationId?: string;
  agentId: string;
  content: string;
  variables?: Record<string, unknown>;
  isPreview?: boolean;
}

