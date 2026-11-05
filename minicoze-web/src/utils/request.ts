// minicoze-web/src/utils/request.ts
import axios, { type AxiosError, type AxiosRequestConfig, type AxiosResponse } from 'axios';
import type { ApiResult } from '../types/api';
import { showError } from './message';

/** 统一基址：VITE_API_BASE_URL（构建期注入，默认 /api） */
export const API_BASE_URL: string = import.meta.env.VITE_API_BASE_URL ?? '/api';

const instance = axios.create({
  baseURL: API_BASE_URL,
  timeout: 10000,
  withCredentials: true,
  headers: { 'Content-Type': 'application/json' }
});

// 响应拦截器：自动解析 {code,message,data}；code !== 0 时用 AntD message 提示并 reject
instance.interceptors.response.use(
  (response: AxiosResponse) => response,
  (error: AxiosError) => {
    showError(error.message || '网络异常');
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

/** 校验业务码：非 0 视为业务失败（HTTP 仍为 200），提示并抛错 */
function unwrap<T>(promise: Promise<AxiosResponse<ApiResult<T>>>): Promise<T> {
  return promise.then((response) => {
    const result = response.data;
    if (result && typeof result.code === 'number' && result.code !== 0) {
      showError(result.message || `请求失败（code=${result.code}）`);
      throw new ApiError(result.message || `code=${result.code}`, result.code, result.data);
    }
    return (result ? result.data : null) as T;
  });
}

/** 类型友好的请求封装：直接返回统一结构中的 data */
export const http = {
  get: <T>(url: string, config?: AxiosRequestConfig): Promise<T> =>
    unwrap<T>(instance.get<ApiResult<T>>(url, config)),
  post: <T>(url: string, data?: unknown, config?: AxiosRequestConfig): Promise<T> =>
    unwrap<T>(instance.post<ApiResult<T>>(url, data, config)),
  put: <T>(url: string, data?: unknown, config?: AxiosRequestConfig): Promise<T> =>
    unwrap<T>(instance.put<ApiResult<T>>(url, data, config)),
  patch: <T>(url: string, data?: unknown, config?: AxiosRequestConfig): Promise<T> =>
    unwrap<T>(instance.patch<ApiResult<T>>(url, data, config)),
  delete: <T>(url: string, config?: AxiosRequestConfig): Promise<T> =>
    unwrap<T>(instance.delete<ApiResult<T>>(url, config))
};

export default instance;
