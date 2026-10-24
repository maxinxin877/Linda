package com.minicoze.server.conversation.vo;

import java.util.List;

 /**
 * 会话列表出参（含分页信息）。
 *
 * @param list     当前页会话
 * @param total    该筛选条件下的总条数（前端据此算总页数）
 * @param page     当前页码，从 1 开始
 * @param size     每页条数
 */
public record ConversationListVO(List<ConversationVO> list, long total, int page, int size) {
}
