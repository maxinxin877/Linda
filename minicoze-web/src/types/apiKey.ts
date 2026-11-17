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
  /**
   * 绑定的智能体 ID。
   * undefined / null = 不限（这类 Key 只能走带 agentId 的地址）。
   */
  agentId?: string;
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
  /**
   * 绑定的智能体 ID。
   *
   * ⚠️ 必须用字符串：雪花 ID 是 19 位，超过 JS 的安全整数上限（2^53），
   * 走 number 会丢精度（2119381890632253441 → 2119381890632253400），
   * 后端按 id 查就查不到，报「智能体不存在或不属于当前用户」。
   * 后端 DTO 是 Long，Jackson 能把字符串精确转成 Long，两种写法都收。
   *
   * 不传 = 不限，此时调用地址必须带 agentId。
   */
  agentId?: string;
}

/** 轮换响应：比 ApiKeyVO 多一个 revokedOldAt（旧值失效时间，不落库） */
export interface RotateResult {
  id?: string;
  name?: string;
  keyPrefix?: string;
  secret?: string;
  revokedOldAt?: string;
}
