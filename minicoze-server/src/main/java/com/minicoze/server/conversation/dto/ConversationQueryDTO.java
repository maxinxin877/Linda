package com.minicoze.server.conversation.dto;

 /**
 * GET /conversations 查询入参。
 *
 * 🔴 userId 不在这里：一律从 JWT 解析，绝不允许前端传。
 * 放到入参等于把越权查询的口子开给客户端。
 *
 * @param agentId 按 Agent 筛选，可空；为空表示该用户的全部会话。
 *                用 Long：DB 层是 BIGINT
 * @param page    页码，从 1 开始
 * @param size    每页条数，服务端夹到 1~100（防止 size=100000 拖垮 DB）
 */
public record ConversationQueryDTO(Long agentId, Integer page, Integer size) {

    /** 页码兜底 */
    public int pageOrDefault() {
        return page == null || page < 1 ? 1 : page;
    }

     /**
     * 每页条数兜底 + 夹紧。
     * 🔴 必须夹紧：不夹的话一个 size=999999 就能把全表拉进内存。
     */
    public int sizeOrDefault() {
        if (size == null || size < 1) {
            return 20;
        }
        return Math.min(size, 100);
    }

    /** 偏移量，由 page/size 推导 */
    public long offset() {
        return (long) (pageOrDefault() - 1) * sizeOrDefault();
    }
}
