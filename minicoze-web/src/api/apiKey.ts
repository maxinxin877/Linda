// minicoze-web/src/api/apiKey.ts
// API Key 管理接口（JWT 域，走 Cookie）。
// 注意：路径不带 /api 前缀 —— axios 的 baseURL 已经是 API_BASE_URL（默认 /api）。
import { http } from '../utils/request';
import type { ApiKeyVO, CreateApiKeyPayload, PageResult, RotateResult } from '../types/apiKey';

/** 列表（脱敏，永不返回明文） */
export const listApiKeys = (page = 1, pageSize = 20): Promise<PageResult<ApiKeyVO>> =>
  http.get<PageResult<ApiKeyVO>>('/v1/api-keys', { params: { page, pageSize } });

/**
 * 创建。
 * 🔴 必须带 Idempotency-Key：防误点双发建出两把 Key。
 * 重放同一把 Key 时返回首次记录，且响应里**没有 secret 字段**（不是 null）。
 */
export const createApiKey = (
  payload: CreateApiKeyPayload,
  idempotencyKey?: string
): Promise<ApiKeyVO> =>
  http.post<ApiKeyVO>('/v1/api-keys', payload, {
    headers: { 'Idempotency-Key': idempotencyKey ?? newIdempotencyKey() }
  });

/** 改名 / 改配额 */
export const updateApiKey = (id: string, payload: CreateApiKeyPayload): Promise<ApiKeyVO> =>
  http.patch<ApiKeyVO>(`/v1/api-keys/${id}`, payload);

/** 撤销（终态不可逆，不删数据） */
export const revokeApiKey = (id: string): Promise<void> =>
  http.delete<void>(`/v1/api-keys/${id}`);

/** 轮换：生成新明文，旧值立即失效，无宽限期 */
export const rotateApiKey = (id: string, reason?: string): Promise<RotateResult> =>
  http.post<RotateResult>(`/v1/api-keys/${id}/rotate`, { reason });

/**
 * 生成幂等键。
 * crypto.randomUUID 只在安全上下文（https / localhost）可用，
 * 用非 localhost 的 http 地址打开时会不可用，这里做兜底。
 */
function newIdempotencyKey(): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return crypto.randomUUID();
  }
  return `idem-${Date.now()}-${Math.random().toString(36).slice(2, 10)}`;
}
