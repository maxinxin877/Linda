// minicoze-web/src/utils/message.ts
// AntD message 的静态方法在 React 18 下会告警：这里持有 <App> 上下文提供的实例。
// 《MiniCoze 公共组件库清单》§7：全队统一通过本文件调用，不直接调用 message.xxx()。
import type { MessageInstance } from 'antd/es/message/interface';

let messageApi: MessageInstance | null = null;

/** 由 AppLayout 在挂载后注入（AntD <App> 提供的实例） */
export function setMessageApi(instance: MessageInstance): void {
  messageApi = instance;
}

/**
 * 统一错误提示：实例未就绪时降级为控制台输出。
 * 文案规范（状态反馈 §5.4）：失败统一为「xxx失败，请重试」。
 */
export function showError(text: string): void {
  if (messageApi) {
    messageApi.error(text);
  } else {
    console.error(`[minicoze-web] ${text}`);
  }
}

/** 统一成功提示。文案规范：成功统一为「xxx成功」。 */
export function showSuccess(text: string): void {
  if (messageApi) {
    messageApi.success(text);
  } else {
    console.log(`[minicoze-web] ${text}`);
  }
}

/** 统一警告提示。用于「用户操作不当」类提示，如未选择文件。 */
export function showWarning(text: string): void {
  if (messageApi) {
    messageApi.warning(text);
  } else {
    console.warn(`[minicoze-web] ${text}`);
  }
}
