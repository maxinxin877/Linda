import type { ConversationMessage } from '@/api/conversations';
import type { PreviewMessage, PreviewMessageStatus } from './previewTypes';

/**
 * 后端消息状态 → 预览面板状态。
 *
 * 两边取值域不同（后端是全大写，面板用小写），不能直接用：
 * STREAMING 的历史记录说明那条消息当时没走完，重进后不该继续显示成「正在生成」，
 * 一律按已结束处理，避免气泡永远转圈。
 */
function toStatus(status: string | null | undefined): PreviewMessageStatus {
  if (status === 'FAILED') return 'error';
  return 'completed';
}

/**
 * 把历史消息转成预览面板用的结构。
 *
 * 后端只持久化最终答案：思维链、工具调用、知识库引用都不入库
 * （见 MessageVO.content 的注释）。所以恢复历史时只能还原角色与正文，
 * 这是后端契约决定的，不是这里漏了字段。
 */
export function toPreviewMessages(history: ConversationMessage[]): PreviewMessage[] {
  return history
    .slice()
    .sort((left, right) => left.seq - right.seq)
    .map((message) => {
      const isUser = message.role === 'USER';
      if (isUser) {
        return { role: 'user' as const, content: message.content ?? '' };
      }
      return {
        role: 'assistant' as const,
        content: message.content ?? '',
        status: toStatus(message.status),
        ...(message.errorMessage ? { errorMessage: message.errorMessage } : {})
      };
    });
}
