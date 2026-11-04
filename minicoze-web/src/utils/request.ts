// minicoze-web/src/utils/request.ts
import axios, { type AxiosError, type AxiosRequestConfig, type AxiosResponse } from 'axios';
import type { ApiResult } from '../types/api';
import { showError } from './message';

/** 统一基址：VITE_API_BASE_URL（构建期注入，默认 /api） */
export const API_BASE_URL: string = import.meta.env.VITE_API_BASE_URL ?? '/api';

const instance = axios.create({
  baseURL: API_BASE_URL,
  timeout: 10000,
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

/** 校验业务码：非 0 视为业务失败（HTTP 仍为 200），提示并抛错 */
function unwrap<T>(promise: Promise<AxiosResponse<ApiResult<T>>>): Promise<T> {
  return promise.then((response) => {
    const result = response.data;
    if (result && typeof result.code === 'number' && result.code !== 0) {
      showError(result.message || `请求失败（code=${result.code}）`);
      return Promise.reject(new Error(result.message || `code=${result.code}`));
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
  // API Key 改名改配额（PATCH）、撤销（DELETE）需要，与上面两个同样走统一解包
  patch: <T>(url: string, data?: unknown, config?: AxiosRequestConfig): Promise<T> =>
    unwrap<T>(instance.patch<ApiResult<T>>(url, data, config)),
  remove: <T>(url: string, config?: AxiosRequestConfig): Promise<T> =>
    unwrap<T>(instance.delete<ApiResult<T>>(url, config))
};

export default instance;
