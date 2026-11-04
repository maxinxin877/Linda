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

// 响应拦截器：把统一结构 {code,message,data} 归一化后交给 unwrap 判定业务码
instance.interceptors.response.use(
  (response: AxiosResponse) => response,
  (error: AxiosError) => {
    // 🔴 2026-10-28 起业务失败可能带真 4xx/5xx（后端按 ErrorCode.httpStatus 逐条映射），
    // axios 会直接走这个失败分支，response 被包在 error.response 里。
    // 若不在这里把 body 里的业务 message 捞出来，前端只能显示 axios 的固定文案
    // 「Request failed with status code 404」，后端精心写的中文提示全部丢失。
    const body = error.response?.data as ApiResult<unknown> | undefined;
    if (body && typeof body.code === 'number' && body.code !== 0) {
      // 是业务错误而非网络错误：用后端文案提示，并把 body 透传给上层
      showError(body.message || `请求失败（code=${body.code}）`);
      return Promise.reject(new Error(body.message || `code=${body.code}`));
    }
    // 真正的网络/超时/非统一结构响应
    showError(error.message || '网络异常');
    return Promise.reject(error);
  }
);

/** 校验业务码：非 0 视为业务失败，提示并抛错（HTTP 状态可能是 200，也可能是 4xx/5xx） */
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
  put: <T>(url: string, data?: unknown, config?: AxiosRequestConfig): Promise<T> =>
    unwrap<T>(instance.put<ApiResult<T>>(url, data, config)),
  // API Key 改名 / 改配额用 PATCH（部分更新语义，不能用 PUT 替代）
  patch: <T>(url: string, data?: unknown, config?: AxiosRequestConfig): Promise<T> =>
    unwrap<T>(instance.patch<ApiResult<T>>(url, data, config)),
  delete: <T>(url: string, config?: AxiosRequestConfig): Promise<T> =>
    unwrap<T>(instance.delete<ApiResult<T>>(url, config))
};

export default instance;
