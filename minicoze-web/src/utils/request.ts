// minicoze-web/src/utils/request.ts
import axios, {
  type AxiosError,
  type AxiosRequestConfig,
  type AxiosResponse,
} from 'axios';
import type { ApiResult } from '../types/api';
import type { CurrentUser } from '../types/auth';
import { showError } from './message';
import { refreshToken } from '../api/auth';
import { setAuthenticated } from './token';
import { generateTraceId, TRACE_ID_HEADER } from './trace';

/**
 * 请求配置：在 AxiosRequestConfig 之上多一个 silent。
 */
export type RequestConfig = AxiosRequestConfig & { silent?: boolean };

/** 统一 API 基址，默认 /api */
export const API_BASE_URL: string = import.meta.env.VITE_API_BASE_URL ?? '/api';

const instance = axios.create({
  baseURL: API_BASE_URL,
  timeout: 10000,
  headers: { 'Content-Type': 'application/json' },
  withCredentials: true,
});

/** 单飞刷新：并发 401 请求共用同一个刷新 Promise */
let refreshing: Promise<CurrentUser> | null = null;

function refreshOnce(): Promise<CurrentUser> {
  if (!refreshing) {
    refreshing = refreshToken().finally(() => {
      refreshing = null;
    });
  }
  return refreshing;
}

/** 请求拦截器：自动添加请求追踪 ID */
instance.interceptors.request.use((config) => {
  config.headers = config.headers ?? new axios.AxiosHeaders();

  if (!config.headers.get(TRACE_ID_HEADER)) {
    config.headers.set(TRACE_ID_HEADER, generateTraceId());
  }

  return config;
});

/** HTTP 状态码对应的通用提示 */
function httpStatusText(status?: number): string | undefined {
  switch (status) {
    case 403:
      return '无权限访问该资源';
    case 404:
      return '请求的资源不存在';
    case 409:
      return '请求冲突，请稍后重试';
    case 429:
      return '请求过于频繁，请稍后再试';
    case 502:
      return 'Agent 服务不可用';
    case 504:
      return 'Agent 服务超时';
    default:
      return undefined;
  }
}

/** 响应拦截器：处理 401 刷新和 HTTP 错误 */
instance.interceptors.response.use(
  (response: AxiosResponse) => response,
  async (error: AxiosError<ApiResult<unknown>>) => {
    const status = error.response?.status;
    const originalRequest = error.config as
      | (AxiosRequestConfig & { _retry?: boolean })
      | undefined;

    // 登录、注册、刷新、登出和 OAuth 回调失败时不触发刷新
    const noRefreshUrls = [
      '/auth/login',
      '/auth/register',
      '/auth/refresh',
      '/auth/logout',
      '/auth/oauth/callback',
    ];

    const isAuthUrl = originalRequest?.url
      ? noRefreshUrls.some((url) => originalRequest.url!.startsWith(url))
      : false;

    const isLoginPage = window.location.pathname === '/login';

    if (
      status === 401 &&
      originalRequest &&
      !originalRequest._retry &&
      !isAuthUrl &&
      !isLoginPage
    ) {
      originalRequest._retry = true;

      try {
        await refreshOnce();
        return instance(originalRequest);
      } catch (refreshError) {
        setAuthenticated(false);

        const returnUrl =
          window.location.pathname + window.location.search;

        window.location.href = `/login?redirect=${encodeURIComponent(returnUrl)}`;

        return Promise.reject(refreshError);
      }
    }

    // silent 请求只抛错，不弹出重复提示
    const backendMessage = error.response?.data?.message;

    if (!(error.config as RequestConfig | undefined)?.silent) {
      showError(
        backendMessage ||
          httpStatusText(status) ||
          error.message ||
          '网络异常'
      );
    }

    return Promise.reject(error);
  }
);

/** 业务失败异常：携带业务错误码和原始 data */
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

/** 解析统一响应结构，非 0 业务码视为失败 */
function unwrap<T>(
  promise: Promise<AxiosResponse<ApiResult<T>>>,
  silent?: boolean
): Promise<T> {
  return promise.then((response) => {
    const result = response.data;

    if (
      result &&
      typeof result.code === 'number' &&
      result.code !== 0
    ) {
      if (!silent) {
        showError(
          result.message || `请求失败（code=${result.code}）`
        );
      }

      return Promise.reject(
        new ApiError(
          result.message || `code=${result.code}`,
          result.code,
          result.data
        )
      );
    }

    return (result ? result.data : null) as T;
  });
}

/** 统一 HTTP 请求封装 */
export const http = {
  get: <T>(url: string, config?: RequestConfig): Promise<T> =>
    unwrap<T>(
      instance.get<ApiResult<T>>(url, config),
      config?.silent
    ),

  post: <T>(
    url: string,
    data?: unknown,
    config?: RequestConfig
  ): Promise<T> =>
    unwrap<T>(
      instance.post<ApiResult<T>>(url, data, config),
      config?.silent
    ),

  put: <T>(
    url: string,
    data?: unknown,
    config?: RequestConfig
  ): Promise<T> =>
    unwrap<T>(
      instance.put<ApiResult<T>>(url, data, config),
      config?.silent
    ),

  patch: <T>(
    url: string,
    data?: unknown,
    config?: RequestConfig
  ): Promise<T> =>
    unwrap<T>(
      instance.patch<ApiResult<T>>(url, data, config),
      config?.silent
    ),

  delete: <T>(url: string, config?: RequestConfig): Promise<T> =>
    unwrap<T>(
      instance.delete<ApiResult<T>>(url, config),
      config?.silent
    ),
};

export default instance;