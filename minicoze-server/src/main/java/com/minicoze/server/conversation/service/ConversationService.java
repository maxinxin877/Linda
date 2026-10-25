package com.minicoze.server.conversation.service;

import com.minicoze.server.conversation.entity.ConversationEntity;
import com.minicoze.server.conversation.vo.ConversationListVO;

/**
 * 会话增删改查 + 软删。
 *
 * 🔴 所有方法的 userId 都由 JWT 解析传入，绝不接受前端入参；跨模块调用方也必须自己解析好再传。
 */
public interface ConversationService {

    /**
     * 插入新会话（延迟创建路径）。调用方负责填好 id/userId/agentId/title，本方法只补时间戳。
     *
     * 🔴 只供 {@code ChatService#prepare} 在事务内调用——会话应在「发第一条消息时」创建。
     */
    void insert(ConversationEntity entity);

    /** 会话列表（排除软删与预览态，按最近更新倒序）。agentId 为 null 表示不筛选 */
    ConversationListVO page(Long userId, Long agentId, Integer page, Integer size);

    /**
     * 会话详情。
     * @throws com.minicoze.server.common.exception.BusinessException 不存在或不属于该用户时统一 40400
     */
    ConversationEntity detail(Long id, Long userId);

    /** 重命名。@return 是否命中（0 行 = 不存在或无权） */
    boolean rename(Long id, Long userId, String title);

    /** 归档（软删，写 deleted_at）。幂等 */
    boolean archive(Long id, Long userId);

    /** 恢复（清空 deleted_at）。幂等 */
    boolean restore(Long id, Long userId);

    /** 彻底删除（物理删，不可逆） */
    boolean deleteHard(Long id, Long userId);

    /**
     * 对话结束后刷新：更新时间 + 最近链路 id。
     * 不带归属条件——id 来自刚落库的实体，不是外部入参。
     */
    void touch(Long conversationId, String traceId);

    /**
     * 取活跃会话实体，供 ChatService 准备阶段使用（只读，不锁行）。
     * @throws com.minicoze.server.common.exception.BusinessException 不存在或无权时 40400
     */
    ConversationEntity requireActive(Long id, Long userId);

    /**
     * 取活跃会话实体并锁住该会话行（FOR UPDATE），供分配 seq 前调用。
     *
     * 🔴 seq 靠 {@code SELECT MAX(seq)+1} 分配，不锁行时两个并发请求会拿到同一 MAX
     * → 分配出重复 seq（实测无锁时四条消息只有两个 seq）。锁会话行把
     * 「取会话 + 分配 seq + 插消息」串行化，不同会话仍完全并行。
     *
     * ⚠️ 只在写事务里调用（锁随事务结束释放）；只读场景用 {@link #requireActive}。
     *
     * @throws com.minicoze.server.common.exception.BusinessException 不存在或无权时 40400
     */
    ConversationEntity requireActiveForUpdate(Long id, Long userId);
}