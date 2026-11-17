package com.minicoze.server.conversation.service.impl;

import java.time.LocalDateTime;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.conversation.entity.ConversationEntity;
import com.minicoze.server.conversation.mapper.AgentTraceMapper;
import com.minicoze.server.conversation.mapper.ConversationMapper;
import com.minicoze.server.conversation.mapper.MessageMapper;
import com.minicoze.server.conversation.service.ConversationService;
import com.minicoze.server.conversation.vo.ConversationListVO;
import com.minicoze.server.conversation.vo.ConversationVO;
import com.minicoze.server.conversation.vo.RecycleBinItemVO;
import com.minicoze.server.conversation.vo.RecycleBinPageVO;

/** {@link ConversationService} 实现。 */
@Service
public class ConversationServiceImpl implements ConversationService {

    private final ConversationMapper conversationMapper;
    private final MessageMapper messageMapper;
    private final AgentTraceMapper agentTraceMapper;

    /** 回收站保留期，与清理任务用同一个配置项，避免「列表说 30 天、实际 7 天就删」 */
    @org.springframework.beans.factory.annotation.Value(
            "${minicoze.conversation.retention-days:30}")
    private int retentionDays;

    public ConversationServiceImpl(ConversationMapper conversationMapper,
                                   MessageMapper messageMapper,
                                   AgentTraceMapper agentTraceMapper) {
        this.conversationMapper = conversationMapper;
        this.messageMapper = messageMapper;
        this.agentTraceMapper = agentTraceMapper;
    }

    @Override
    public void insert(ConversationEntity entity) {
        // 时间戳兜底：调用方填过就不覆盖
        LocalDateTime now = LocalDateTime.now();
        if (entity.getCreatedAt() == null) {
            entity.setCreatedAt(now);
        }
        if (entity.getUpdatedAt() == null) {
            entity.setUpdatedAt(now);
        }
        conversationMapper.insert(entity);
    }

    @Override
    public ConversationListVO page(Long userId, Long agentId, Integer page, Integer size) {
        int p = (page == null || page < 1) ? 1 : page;
        int s = (size == null || size < 1) ? 20 : Math.min(size, 100);

        long total = conversationMapper.countConversations(userId, agentId);
        // 最后一页不必再查：offset 已超总数时返回空列表即可
        if ((long) (p - 1) * s >= total) {
            return new ConversationListVO(java.util.List.of(), total, p, s);
        }
        return new ConversationListVO(
                conversationMapper.selectConversationList(userId, agentId, s, (long) (p - 1) * s)
                        .stream().map(ConversationVO::from).toList(),
                total, p, s);
    }

    @Override
    public ConversationEntity detail(Long id, Long userId) {
        ConversationEntity entity = conversationMapper.selectActiveByIdAndUser(id, userId);
        if (entity == null) {
            // 「不存在」与「不属于你」抛同一个码，避免泄露资源存在性
            throw new BusinessException(ErrorCode.NOT_FOUND);
        }
        return entity;
    }

    @Override
    public boolean rename(Long id, Long userId, String title) {
        // 判 null 与截断一起做：接口是 public 的，@Valid 的 @NotBlank 只保护 HTTP 入口，
        //    内部调用（含将来的批处理、数据迁移）传 null 会在这里 NPE。
        //    下面注释原本就写了「@Size 校验可能被绕过（如内部调用）」——同一个理由对 null 也成立。
        if (title == null) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "title 不能为空");
        }
        // 截断到 255（与 title 列宽一致）——@Size 校验可能被绕过（如内部调用）
        String safe = title.length() > 255 ? title.substring(0, 255) : title;
        return conversationMapper.rename(id, userId, safe, LocalDateTime.now()) > 0;
    }

    @Override
    public boolean archive(Long id, Long userId) {
        // 先校验归属：archive SQL 里虽有 deleted_at IS NULL 但不带 user_id，
        // 直接调用会归档别人的会话
        detail(id, userId);

        if (conversationMapper.archive(id, LocalDateTime.now()) > 0) {
            return true;
        }
        /*
          更新 0 行的两种情况，语义不同：

          - 已归档：幂等成功。用户连点两次、或前端重复提交，都不该报错
          - 已删除：不能归档一条在回收站里的会话。此时 detail() 已经放行过了
            （它只排除 deleted_at），所以这里必须显式判一次，
            否则会返回 true 让前端以为归档成功，而实际什么也没发生
        */
        ConversationEntity current = conversationMapper.selectActiveByIdAndUser(id, userId);
        return current != null && current.isArchived();
    }

    @Override
    public boolean unarchive(Long id, Long userId) {
        detail(id, userId);
        // 未归档时取消一次返回 0，按幂等成功处理（与 archive 同一口径）
        conversationMapper.unarchive(id);
        return true;
    }

    @Override
    public ConversationListVO archivedPage(Long userId, Long agentId, Integer page, Integer size) {
        int p = (page == null || page < 1) ? 1 : page;
        int s = (size == null || size < 1) ? 20 : Math.min(size, 100);

        long total = conversationMapper.countArchived(userId, agentId);
        // 最后一页不必再查：offset 已超总数时返回空列表即可
        if ((long) (p - 1) * s >= total) {
            return new ConversationListVO(java.util.List.of(), total, p, s);
        }
        return new ConversationListVO(
                conversationMapper.selectArchived(userId, agentId, s, (long) (p - 1) * s)
                        .stream().map(ConversationVO::from).toList(),
                total, p, s);
    }

    @Override
    public boolean moveToRecycleBin(Long id, Long userId) {
        // 先处理「已在回收站」：detail() 只查活跃行（deleted_at IS NULL），
        // 已删除的会话在那里直接抛 40400，走不到下面的幂等分支。
        // 重复删除必须是幂等成功——用户连点两次、或网络重试，都不该报错。
        if (conversationMapper.selectDeletedByIdAndUser(id, userId) != null) {
            return true;
        }

        // 再校验归属，保证「不存在 / 无权」与列表同口径返回 40400，不泄露存在性
        detail(id, userId);

        if (conversationMapper.moveToRecycleBin(id, userId, LocalDateTime.now()) > 0) {
            return true;
        }
        // 极端并发下：查的时候还在，更新时已被另一请求删除。再确认一次仍按幂等处理
        return conversationMapper.selectDeletedByIdAndUser(id, userId) != null;
    }    /**
     * 彻底删除预览会话。
     *
     * 事务边界：删消息和删会话必须在同一个事务里。分开写的话，中间失败会留下
     * 「会话没了但消息还在」的孤儿消息 —— 它们永远查不到，也永远不会被清理任务
     * 扫到（那个任务按 conversation 表驱动）。
     *
     * 先删消息再删会话：反过来的话，一旦会话先删成功、消息删除失败，
     * 孤儿消息同样无法定位。
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean purgePreviewConversation(Long id, Long userId) {
        if (id == null || userId == null) {
            return false;
        }

        /*
          先确认这是一条属于该用户的预览会话。
          不校验而直接 DELETE，删不掉时无法区分「本来就没有」（幂等成功）
          与「有但不属于你 / 不是预览」（应拒绝），调用方拿不到准确语义。

          不存在、不属于本人、或不是预览会话 —— 一律返回 false，不区分这几种，
          避免通过响应差异探测别人的会话 id 是否存在。
        */
        ConversationEntity conversation = conversationMapper.selectActiveByIdAndUser(id, userId);
        if (conversation == null || !Boolean.TRUE.equals(conversation.getIsPreview())) {
            return false;
        }

        /*
          删除顺序：链路 -> 消息 -> 会话。

          agent_trace 必须最先删：它的 DELETE 靠 EXISTS 子查询判断这确实是一条
          预览会话，一旦 conversation 行先被删掉，那个子查询就查不到，
          trace 会静默删 0 条 —— 表现为「会话删了，链路页还留着记录」。

          消息在会话之前删：反过来的话会话先没了，消息按 conversation_id
          再也定位不到，成为永远查不到的孤儿行。
        */
        agentTraceMapper.deleteByPreviewConversation(id);
        messageMapper.deleteByConversation(id);
        return conversationMapper.purgePreviewById(id, userId) > 0;
    }



    @Override
    public int moveAllToRecycleBinByAgent(Long agentId, Long userId) {
        if (agentId == null) {
            return 0;
        }
        /*
          不做「先查有没有会话再更新」：那多一次往返且中间有窗口。
          直接一条 UPDATE，返回的受影响行数就是真实移入回收站的条数。

          deleted_by 传调用方给的 userId —— 能删 Agent 的人就是这些会话的主人，
          SQL 里因此不再按 user_id 过滤（那是单条删除才需要的越权校验，
          这里归属已由核心 A 的 softDeleteOwned 校验过）。
        */
        int affected = conversationMapper.moveAllToRecycleBinByAgent(
                agentId, userId, LocalDateTime.now());
        return affected;
    }

    @Override
    public RecycleBinPageVO recycleBin(Long userId, Integer page, Integer size) {
        int p = (page == null || page < 1) ? 1 : page;
        int s = (size == null || size < 1) ? 20 : Math.min(size, 100);
        int days = Math.max(retentionDays, 1);

        long total = conversationMapper.countRecycleBin(userId);
        if ((long) (p - 1) * s >= total) {
            return new RecycleBinPageVO(java.util.List.of(), total, p, s, days);
        }
        return new RecycleBinPageVO(
                conversationMapper.selectRecycleBin(userId, s, (long) (p - 1) * s)
                        .stream().map(entity -> RecycleBinItemVO.of(entity, days)).toList(),
                total, p, s, days);
    }

    @Override
    public boolean restore(Long id, Long userId) {
        // restoreWithUser 同时清 purge_scheduled_at：进了清理候选的会话被恢复后，
        // 若不清候选标记，下一次清理仍会把它删掉
        return conversationMapper.restoreWithUser(id, userId) > 0;
    }

    @Override
    public boolean purge(Long id) {
        // 先删消息再删会话：反过来的话删完会话就找不到属于它的消息，消息变永久孤儿。
        // 两步都不在同一个事务里也行——都按 id 幂等，重跑安全
        messageMapper.deleteByConversation(id);
        return conversationMapper.purgeById(id) > 0;
    }

    @Override
    public int markPurgeCandidates(int retentionDays) {
        int days = Math.max(retentionDays, 1);
        LocalDateTime cutoff = LocalDateTime.now().minusDays(days);
        return conversationMapper.markPurgeCandidates(cutoff, LocalDateTime.now());
    }

    @Override
    public int purgeReady(int bufferDays, int batchSize) {
        int buffer = Math.max(bufferDays, 0);
        int limit = batchSize < 1 ? 500 : batchSize;
        LocalDateTime cutoff = LocalDateTime.now().minusDays(buffer);

        int purged = 0;
        java.util.List<ConversationEntity> ready =
                conversationMapper.selectPurgeReady(cutoff, limit);
        for (ConversationEntity entity : ready) {
            purge(entity.getId());
            purged++;
        }
        return purged;
    }

    @Override
    public void touch(Long conversationId, String traceId) {
        conversationMapper.touch(conversationId, traceId, LocalDateTime.now());
    }

    @Override
    public ConversationEntity requireActive(Long id, Long userId) {
        return detail(id, userId);
    }

    @Override
    public ConversationEntity requireActiveForUpdate(Long id, Long userId) {
        // FOR UPDATE 锁住会话行：分配 seq 前必须串行化同一会话，否则两个并发请求
        //    SELECT MAX(seq) 会拿到同一个值 → 撞号。锁随事务结束释放。
        ConversationEntity entity = conversationMapper.selectActiveByIdAndUserForUpdate(id, userId);
        if (entity == null) {
            // 与 detail 同口径：不泄露资源存在性
            throw new BusinessException(ErrorCode.NOT_FOUND);
        }
        return entity;
    }
}
