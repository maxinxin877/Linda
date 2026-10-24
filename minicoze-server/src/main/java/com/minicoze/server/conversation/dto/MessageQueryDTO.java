package com.minicoze.server.conversation.dto;

/**
 * GET /conversations/{id}/messages 查询入参（历史分页）。
 *
 * 🔴 conversationId 用 Long：DB 层是 BIGINT。
 *
 * @param conversationId 会话 id
 * @param cursor         游标：只返回 seq 小于它的记录；首页传 null
 * @param limit          每页条数，服务端夹到 1~200
 */
public record MessageQueryDTO(Long conversationId, Integer cursor, Integer limit) {

    public int limitOrDefault() {
        if (limit == null || limit < 1) {
            return 50;
        }
        return Math.min(limit, 200);
    }
}
