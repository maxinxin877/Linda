// minicoze-web/src/utils/message.ts
// AntD message 的静态方法在 React 18 下会告警：这里持有 <App> 上下文提供的实例
import type { MessageInstance } from 'antd/es/message/interface';

let messageApi: MessageInstance | null = null;

/** 由 main.tsx / AppLayout 在挂载后注入（AntD <App> 提供的实例） */
export function setMessageApi(instance: MessageInstance): void {
  messageApi = instance;
}

/** 统一错误提示：实例未就绪时降级为控制台输出 */
export function showError(text: string): void {
  if (messageApi) {
    messageApi.error(text);
  } else {
    console.error(`[minicoze-web] ${text}`);
  }
}

/** 成功提示：文案统一「xxx成功」 */
export function showSuccess(text: string): void {
  if (messageApi) {
    messageApi.success(text);
  } else {
    console.info(`[minicoze-web] ${text}`);
  }
}

/** 警告提示：用户操作不当时的轻提示 */
export function showWarning(text: string): void {
  if (messageApi) {
    messageApi.warning(text);
  } else {
    console.warn(`[minicoze-web] ${text}`);
  }
}

/**
 * 与 AntD message 静态方法同名的代理对象，方便直接使用 message.success/error 等。
 * 实例未就绪时统一降级到控制台，避免 React 18 静态方法告警。
 */
export const message: MessageInstance = new Proxy({} as MessageInstance, {
  get(_target, prop: keyof MessageInstance) {
    return (...args: unknown[]) => {
      if (messageApi && typeof messageApi[prop] === 'function') {
        // eslint-disable-next-line @typescript-eslint/no-explicit-any
        return (messageApi[prop] as any)(...args);
      }
      const fallback = prop === 'success' || prop === 'info' ? console.log
        : prop === 'warning' ? console.warn
        : prop === 'error' ? console.error
        : console.log;
      fallback(`[minicoze-web] message.${String(prop)}:`, ...args);
    };
  }
});
