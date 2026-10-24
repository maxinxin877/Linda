package com.minicoze.server.conversation.vo;

import java.util.List;

 /**
 * 消息分页出参（游标分页，非 offset分页）。
 *
 * 🔴 为什么用游标不用 offset：offset 分页在「继续对话」场景会错乱——
 * 用户翻页过程中又发了新消息，页码整体后移，已看过的消息会重复出现。
 * 游标基于 seq（单调递增且不变），继续往下翻结果稳定。
 *
 * @param nextCursor 下一页游标；无更多时为 null
 */
public record MessagePageVO(List<MessageVO> list, long total, Integer nextCursor) {
}
