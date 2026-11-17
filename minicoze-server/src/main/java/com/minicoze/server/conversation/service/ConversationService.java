package com.minicoze.server.conversation.service;

import com.minicoze.server.conversation.entity.ConversationEntity;
import com.minicoze.server.conversation.vo.ConversationListVO;
import com.minicoze.server.conversation.vo.RecycleBinPageVO;

/**
 * 会话增删改查 + 软删。
 *
 * 所有方法的 userId 都由 JWT 解析传入，绝不接受前端入参；跨模块调用方也必须自己解析好再传。
 */
public interface ConversationService {

    /**
     * 插入新会话（延迟创建路径）。调用方负责填好 id/userId/agentId/title，本方法只补时间戳。
     *
     * 只供 {@code ChatService#prepare} 在事务内调用——会话应在「发第一条消息时」创建。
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

    /**
     * 归档（写 archived_at）。**与移入回收站是两件事**：归档后会话仍在列表中可见可恢复，
     * 不进回收站。幂等：已归档的重复调用返回 true。
     *
     * @return false 表示会话已在回收站（不能归档一条待删除的会话）
     */
    boolean archive(Long id, Long userId);

    /** 取消归档。幂等：未归档时也返回 true */
    boolean unarchive(Long id, Long userId);

    /**
     * 某个 Agent 下的归档会话列表。
     *
     * agentId **必填**：每个用户有自己的 Agent，归档列表按 Agent 组织，
     * 不提供跨 Agent 的全量查询（那会让用户在一个列表里看到互相无关的会话）。
     *
     * 已移入回收站的会话不出现在这里 —— 删除优先于归档。
     */
    ConversationListVO archivedPage(Long userId, Long agentId, Integer page, Integer size);

    /**
     * 移入回收站：写 deleted_at 与 deleted_by，保留期内可恢复。
     *
     * 与 {@link #archive} 的区别：这里同时记录删除人，且归属校验写进 SQL。
     * 前端「删除会话」应走这个方法。
     *
     * 幂等：会话已在回收站时返回 true，不重复写时间戳。
     */
    boolean moveToRecycleBin(Long id, Long userId);

    /** 回收站列表（已删除、未进入清理候选）。按删除时间倒序 */
    RecycleBinPageVO recycleBin(Long userId, Integer page, Integer size);

    /** 恢复（清空 deleted_at 与 purge_scheduled_at）。幂等 */
    boolean restore(Long id, Long userId);

    /**
     * 物理删除会话及其消息。**只供清理任务调用**，不对外暴露。
     *
     * agent_trace 刻意不删：链路是观测数据，价值独立于会话是否存在，
     * 保留它才能事后回答「这个用户那段时间调用了什么」。
     *
     * @return 是否命中
     */
    boolean purge(Long id);

    /** 两段式清理第一段：给删除时间超过保留期的会话打候选标记，返回打标条数 */
    int markPurgeCandidates(int retentionDays);

    /** 两段式清理第二段：删除已等满缓冲期的候选会话，返回删除条数 */
    int purgeReady(int bufferDays, int batchSize);

    /**
     * 某个 Agent 被删除时，把它的所有会话一并移入回收站。
     *
     * 供核心 A 删除 Agent 时调用（经 adapter 转发，不让 agent 包直接依赖本模块）。
     * 用的是软删而非物理删除：Agent 本身也是软删，两者对等；误删还能从回收站捞回来。
     *
     * 不删 agent_trace：链路是观测数据，价值独立于会话是否存在（团队既定口径）。
     *
     * 幂等：重复调用不会重复写时间戳，也不会把已恢复的会话再删一次
     * （只处理 deleted_at IS NULL 的行）。
     *
     * @param agentId 被删除的 Agent
     * @param userId  Agent 的创建者，会写进会话的 deleted_by（回收站据此展示删除人）
     * @return 本次移入回收站的会话条数（0 表示本来就没有活跃会话）
     */
    int moveAllToRecycleBinByAgent(Long agentId, Long userId);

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
     * seq 靠 {@code SELECT MAX(seq)+1} 分配，不锁行时两个并发请求会拿到同一 MAX
     * → 分配出重复 seq（实测无锁时四条消息只有两个 seq）。锁会话行把
     * 「取会话 + 分配 seq + 插消息」串行化，不同会话仍完全并行。
     *
     * 只在写事务里调用（锁随事务结束释放）；只读场景用 {@link #requireActive}。
     *
     * @throws com.minicoze.server.common.exception.BusinessException 不存在或无权时 40400
     */
    ConversationEntity requireActiveForUpdate(Long id, Long userId);

    /**
     * 彻底删除一条预览会话及其全部消息（物理删除，不进回收站）。
     *
     * 为什么不走 moveToRecycleBin：预览会话是 Agent 搭建页「试聊」产生的临时数据，
     * 用户点「清空」的语义就是「不要了」。进回收站反而会让这些临时会话
     * 涌进用户的回收站列表，比留在库里更难解释。
     *
     * 为什么必须物理删而不是留空：这些数据没有任何后续用途，
     * 而清理任务只处理「已进回收站」（deleted_at IS NOT NULL）的会话，
     * 预览会话从没进过回收站，留着就是永久死数据。
     *
     * 只删 is_preview = TRUE 且属于该用户的会话；任一条件不符返回 false，
     * 调用方按「已不存在」处理（幂等，重复点击不应报错）。
     *
     * @return 是否真的删掉了一条
     */
    boolean purgePreviewConversation(Long id, Long userId);
}