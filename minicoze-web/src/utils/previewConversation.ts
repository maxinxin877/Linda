/**
 * Agent 预览会话 id 的本地持久化。
 *
 * 为什么需要它：预览会话在后端被标记为 is_preview=TRUE，而会话列表接口
 * 刻意带上 `is_preview = FALSE` 过滤，所以它不会出现在 GET /conversations 里。
 * 前端原来只把这个 id 放在 React state 里，一旦离开页面就丢了，
 * 重进时既找不到旧会话、也无法续聊，表现为「回到空白页」。
 *
 * 后端并没有封死这条路：GET /conversations/{id}/messages 只校验归属，
 * 不做预览态过滤。所以只要把 id 记住并按 id 拉历史，就能恢复完整上下文。
 *
 * 存储口径：每个 Agent 一个 id，key 里带 agentId。
 * 用户要求「一个智能体只有一个预览会话」，清空时要显式丢弃旧 id 才能开新的。
 */

const KEY_PREFIX = 'agent_preview_conversation:';

function storageKey(agentId: string): string {
  return `${KEY_PREFIX}${agentId}`;
}

export function readPreviewConversationId(agentId: string): string | undefined {
  if (!agentId) return undefined;
  try {
    const value = window.localStorage.getItem(storageKey(agentId));
    return value && value.trim() ? value : undefined;
  } catch {
    // 隐私模式下 localStorage 可能直接抛异常，预览退化成“每次新会话”即可，不该阻断页面
    return undefined;
  }
}

export function writePreviewConversationId(agentId: string, conversationId: string | undefined): void {
  if (!agentId) return;
  try {
    if (conversationId) {
      window.localStorage.setItem(storageKey(agentId), conversationId);
    } else {
      window.localStorage.removeItem(storageKey(agentId));
    }
  } catch {
    // 同上：写不进去不影响当前会话内的续聊
  }
}
