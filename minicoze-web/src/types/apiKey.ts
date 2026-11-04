// minicoze-web/src/types/apiKey.ts
// 与后端 com.minicoze.server.openapi.vo.ApiKeyVO / PageResponseVO / RotateResponseVO 对齐。
// ⚠️ 后端 VO 上有 @JsonInclude(NON_NULL)，值为 null 的字段不会出现，所以这里全部可选。

export interface ApiKeyVO {
  id: string;
  name?: string;
  /** 明文，仅在「创建」和「轮换」的响应里出现一次，之后永远拿不到 */
  secret?: string;
  /** 前缀，如 sk-jw */
  keyPrefix?: string;
  /** 脱敏值，如 sk-jw****abcd，列表展示用 */
  maskedKey?: string;
  qpsLimit?: number;
  dailyLimit?: number;
  /** active / revoked */
  status?: string;
  lastUsedAt?: string;
  createdAt?: string;
  revokedAt?: string;
}

export interface PageResult<T> {
  list: T[];
  total: number;
  page: number;
  pageSize: number;
  hasMore: boolean;
}

export interface CreateApiKeyPayload {
  name?: string;
  qpsLimit?: number;
  dailyLimit?: number;
}

/** 轮换响应：比 ApiKeyVO 多一个 revokedOldAt（旧值失效时间，不落库） */
export interface RotateResult {
  id?: string;
  name?: string;
  keyPrefix?: string;
  secret?: string;
  revokedOldAt?: string;
}
