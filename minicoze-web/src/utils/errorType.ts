// minicoze-web/src/utils/errorType.ts
import type { AxiosError } from 'axios';
import type { ApiResult } from '../types/api';
import type { ErrorType } from '../components/status/ErrorState';

/**
 * 把 request 层抛出的错误翻译成 ErrorState 的分类。toast 已由 request 拦截器弹过，
 * 这里只决定页面显示哪一副空壳，不再重复提示。
 * 单独成文件：规则要求组件模块只导出组件，否则该文件的 HMR 会失效。
 */
export function errorTypeOf(error: unknown): ErrorType {
  const err = error as AxiosError;
  // unwrap() 抛的是普通 Error：HTTP 本身成功（只是业务码非 0），没有 HTTP 语义可谈
  if (!err?.isAxiosError) return 'custom';

  const status = err.response?.status;
  if (status === 403) return 'permission';
  if (status === 404) return 'notfound';
  if (status && status >= 500) return 'server';
  if (!err.response) return err.code === 'ECONNABORTED' ? 'timeout' : 'network';
  return 'custom';
}

/**
 * 取一句能直接展示给用户的失败原因（弹窗内联显示用，toast 仍由 request 拦截器负责）。
 * 顺序：后端业务 message > unwrap() 抛出的 Error.message > 兜底文案；
 * 不用 axios 自带的 "Request failed with status code 404"，那是给开发者看的英文。
 */
export function errorTextOf(error: unknown, fallback = '请求失败'): string {
  const err = error as AxiosError<ApiResult<unknown>>;
  const backendMessage = err?.response?.data?.message;
  if (typeof backendMessage === 'string' && backendMessage.trim()) return backendMessage;
  if (err instanceof Error && err.message) return err.message;
  return fallback;
}
