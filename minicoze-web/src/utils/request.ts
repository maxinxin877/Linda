// minicoze-web/src/utils/request.ts
import axios, { type AxiosError, type AxiosRequestConfig, type AxiosResponse } from 'axios';
import type { ApiResult } from '../types/api';
import type { CurrentUser } from '../types/auth';
import { showError } from './message';
import { refreshToken } from '../api/auth';
import { setAuthenticated } from './token';
import { generateTraceId, TRACE_ID_HEADER } from './trace';

/**
 * 请求配置：在 AxiosRequestConfig 之上多一个 `silent`。
 *
 * 拦截器与 unwrap 默认会把每个失败都弹成 toast，这对单页单请求是对的；
 * 但「列表 + 并发拉 N 个详情」这类扇出场景，后端一挂就会叠出 N+1 条一模一样的提示，
 * 看起来像页面做坏了。silent=true 让这一次请求只抛错、不弹 toast，由调用方自己降级。
 */
export type RequestConfig = AxiosRequestConfig & { silent?: boolean };

/** 统一基址：VITE_API_BASE_URL（构建期注入，默认 /api） */
export const API_BASE_URL: string = import.meta.env.VITE_API_BASE_URL ?? '/api';

const instance = axios.create({
  baseURL: API_BASE_URL,
  timeout: 10000,
  headers: { 'Content-Type': 'application/json' },
  withCredentials: true // 允许携带 httpOnly Cookie
});

/**
 * 单飞刷新：`_retry` 挂在各自的 AxiosRequestConfig 上，不是全局锁。
 * 页面并发 3 个请求全 401（/auth/me、对话列表、Agent 列表）时会打出 3 次
 * POST /auth/refresh 并下发 3 组 Cookie，这里复用同一个 Promise 只刷一次。
 */
let refreshing: Promise<CurrentUser> | null = null;

function refreshOnce(): Promise<CurrentUser> {
  if (!refreshing) {
    refreshing = refreshToken().finally(() => {
      refreshing = null;
    });
  }
  return refreshing;
}

// 请求拦截器：每次请求自动带上 X-Trace-Id，方便后端链路追踪
instance.interceptors.request.use((config) => {
  config.headers = config.headers ?? new axios.AxiosHeaders();
  if (!config.headers.get(TRACE_ID_HEADER)) {
    config.headers.set(TRACE_ID_HEADER, generateTraceId());
  }
  return config;
});

// 响应拦截器：自动解析 {code,message,data}；HTTP 401 时尝试刷新令牌；其它状态码按错误码表提示
instance.interceptors.response.use(
  (response: AxiosResponse) => response,
  async (error: AxiosError<ApiResult<unknown>>) => {
    const status = error.response?.status;
    const originalRequest = error.config as AxiosRequestConfig & { _retry?: boolean };

    // 登录/注册/刷新/登出/OAuth 回调本身失败时不触发刷新，避免死循环
    const noRefreshUrls = ['/auth/login', '/auth/register', '/auth/refresh', '/auth/logout', '/auth/oauth/callback'];
    const isAuthUrl = originalRequest.url ? noRefreshUrls.some((url) => originalRequest.url!.startsWith(url)) : false;
    const isLoginPage = window.location.pathname === '/login';

    if (status === 401 && !originalRequest._retry && !isAuthUrl && !isLoginPage) {
      originalRequest._retry = true;
      try {
        await refreshOnce();
        return instance(originalRequest);
      } catch (refreshError) {
        setAuthenticated(false);
        const returnUrl = window.location.pathname + window.location.search;
        window.location.href = `/login?redirect=${encodeURIComponent(returnUrl)}`;
        return Promise.reject(refreshError);
      }
    }

    // 优先使用后端返回的业务 message，其次按 HTTP 状态给通用提示
    // silent 请求只抛错不弹提示，由调用方自己降级（并发扇出场景后端一挂会叠出 N 条同款 toast）
    const backendMessage = error.response?.data?.message;
    if (!(error.config as RequestConfig | undefined)?.silent) {
      showError(backendMessage || httpStatusText(status) || error.message || '网络异常');
    }
    return Promise.reject(error);
  }
);

/** 业务失败异常：带业务错误码与原始 data（供调用方按 code 分支处理） */
export class ApiError extends Error {
  readonly code?: number;
  readonly data?: unknown;
  constructor(message: string, code?: number, data?: unknown) {
    super(message);
    this.name = 'ApiError';
    this.code = code;
    this.data = data;
  }
}

function httpStatusText(status?: number): string | undefined {
  switch (status) {
    case 403: return '无权限访问该资源';
    case 404: return '请求的资源不存在';
    case 409: return '请求冲突，请稍后重试';
    case 429: return '请求过于频繁，请稍后再试';
    case 502: return 'Agent 服务不可用';
    case 504: return 'Agent 服务超时';
    default: return undefined;
  }
}

/** 校验业务码：非 0 视为业务失败（HTTP 可能是 200，也可能是 4xx/5xx，方案 A），提示并抛错；silent 时只抛错不提示 */
function unwrap<T>(
  promise: Promise<AxiosResponse<ApiResult<T>>>,
  silent?: boolean
): Promise<T> {
  return promise.then((response) => {
    const result = response.data;
    if (result && typeof result.code === 'number' && result.code !== 0) {
      if (!silent) {
        showError(result.message || `请求失败（code=${result.code}）`);
      }
      // 抛 ApiError（携带 code/data），调用方可用 instanceof ApiError 按业务码分支处理
      return Promise.reject(
        new ApiError(result.message || `code=${result.code}`, result.code, result.data)
      );
    }
    return (result ? result.data : null) as T;
  });
}

/** 类型友好的请求封装：直接返回统一结构中的 data */
export const http = {
  get: <T>(url: string, config?: RequestConfig): Promise<T> =>
    unwrap<T>(instance.get<ApiResult<T>>(url, config), config?.silent),
  post: <T>(url: string, data?: unknown, config?: RequestConfig): Promise<T> =>
    unwrap<T>(instance.post<ApiResult<T>>(url, data, config), config?.silent),
  put: <T>(url: string, data?: unknown, config?: RequestConfig): Promise<T> =>
    unwrap<T>(instance.put<ApiResult<T>>(url, data, config), config?.silent),
  patch: <T>(url: string, data?: unknown, config?: RequestConfig): Promise<T> =>
    unwrap<T>(instance.patch<ApiResult<T>>(url, data, config), config?.silent),
  delete: <T>(url: string, config?: RequestConfig): Promise<T> =>
    unwrap<T>(instance.delete<ApiResult<T>>(url, config), config?.silent)
};

export default instance;
