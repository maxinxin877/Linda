package com.minicoze.server.conversation.service.impl;

import java.time.LocalDateTime;

import org.springframework.stereotype.Service;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.conversation.entity.ConversationEntity;
import com.minicoze.server.conversation.mapper.ConversationMapper;
import com.minicoze.server.conversation.service.ConversationService;
import com.minicoze.server.conversation.vo.ConversationListVO;
import com.minicoze.server.conversation.vo.ConversationVO;

/** {@link ConversationService} 实现。 */
@Service
public class ConversationServiceImpl implements ConversationService {

    private final ConversationMapper conversationMapper;

    public ConversationServiceImpl(ConversationMapper conversationMapper) {
        this.conversationMapper = conversationMapper;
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
            // 🔴 「不存在」与「不属于你」抛同一个码，避免泄露资源存在性
            throw new BusinessException(ErrorCode.NOT_FOUND);
        }
        return entity;
    }

    @Override
    public boolean rename(Long id, Long userId, String title) {
        // 🔴 判 null 与截断一起做：接口是 public 的，@Valid 的 @NotBlank 只保护 HTTP 入口，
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
        // 先校验归属再软删：softDelete SQL 不带 user_id，防越权删他人会话
        detail(id, userId);
        return conversationMapper.softDelete(id, LocalDateTime.now()) > 0;
    }

    @Override
    public boolean restore(Long id, Long userId) {
        return conversationMapper.restoreWithUser(id, userId) > 0;
    }

    @Override
    public boolean deleteHard(Long id, Long userId) {
        return conversationMapper.deleteHard(id, userId) > 0;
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
        // 🔴 FOR UPDATE 锁住会话行：分配 seq 前必须串行化同一会话，否则两个并发请求
        //    SELECT MAX(seq) 会拿到同一个值 → 撞号。锁随事务结束释放。
        ConversationEntity entity = conversationMapper.selectActiveByIdAndUserForUpdate(id, userId);
        if (entity == null) {
            // 与 detail 同口径：不泄露资源存在性
            throw new BusinessException(ErrorCode.NOT_FOUND);
        }
        return entity;
    }
}