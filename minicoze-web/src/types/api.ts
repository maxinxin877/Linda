// minicoze-web/src/types/api.ts

/** 涓庡悗绔?com.minicoze.server.common.Result 瀵归綈鐨勭粺涓€鍝嶅簲缁撴瀯 */
export interface ApiResult<T = unknown> {
  code: number;
  message: string;
  data: T;
}

/** GET /api/health 鐨?data */
export interface HealthData {
  service: string;
  status: string;
}

/** 瀵硅瘽璇锋眰浣撳崰浣嶏紙涓嶅疄鐜扮湡瀹炰笟鍔★級 */
/**
 * 一条待发送 / 已发送的附件引用。
 *
 * 与后端 out 参的 ConversationAttachment 区别：这里没有数据库行 id，
 * 因为「刚上传、还没发出去」时后端还没写 message_attachment 行。
 */
export interface ChatAttachmentRef {
  fileId: string;
  fileName: string;
  /** IMAGE 走图片渲染；DOCUMENT 走文件卡片 */
  kind: 'IMAGE' | 'DOCUMENT';
}

export interface ChatRequest {
  conversationId?: string;
  agentId: string;
  content: string;
  variables?: Record<string, unknown>;
  isPreview?: boolean;
  /**
   * 本轮附件（来自 /upload 的 fileId），最多 3 个。
   *
   * 与 content 至少传一样：允许「只丢一个文件不打字」，
   * 校验在后端业务层做（DTO 层的注解表达不了这种「或」关系）。
   */
  attachmentIds?: string[];
}

