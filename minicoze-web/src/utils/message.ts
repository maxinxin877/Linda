// minicoze-web/src/utils/message.ts
// AntD message 的静态方法在 React 18 下会告警：这里持有 <App> 上下文提供的实例
import type { MessageInstance } from 'antd/es/message/interface';

let messageApi: MessageInstance | null = null;

/** 由 AppLayout 在挂载后注入（AntD <App> 提供的实例） */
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
