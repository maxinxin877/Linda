// minicoze-web/src/utils/message.ts
import type { MessageInstance } from 'antd/es/message/interface';

let messageApi: MessageInstance | null = null;

/** 由 AppLayout 在挂载后注入（AntD <App> 提供的实例） */
export function setMessageApi(instance: MessageInstance): void {
  messageApi = instance;
}

/** 统一成功提示 */
export function showSuccess(text: string): void {
  if (messageApi) {
    messageApi.success(text);
  } else {
    console.log(`[minicoze-web] Success: ${text}`);
  }
}

/** 统一错误提示 */
export function showError(text: string): void {
  if (messageApi) {
    messageApi.error(text);
  } else {
    console.error(`[minicoze-web] Error: ${text}`);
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
