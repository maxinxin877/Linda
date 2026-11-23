package com.minicoze.server.conversation.service.impl;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;

import com.minicoze.server.common.constant.MessageStatus;
import com.minicoze.server.conversation.vo.MessagePageVO;
import com.minicoze.server.conversation.entity.MessageAttachmentEntity;
import com.minicoze.server.conversation.entity.MessageEntity;
import com.minicoze.server.conversation.mapper.MessageAttachmentMapper;
import com.minicoze.server.conversation.mapper.MessageMapper;
import com.minicoze.server.conversation.service.MessageService;
import com.minicoze.server.conversation.vo.MessageAttachmentVO;
import com.minicoze.server.conversation.vo.MessageVO;

/** {@link MessageService} 实现。 */
@Service
public class MessageServiceImpl implements MessageService {

    private final MessageMapper messageMapper;
    private final MessageAttachmentMapper attachmentMapper;

    public MessageServiceImpl(MessageMapper messageMapper,
                              MessageAttachmentMapper attachmentMapper) {
        this.messageMapper = messageMapper;
        this.attachmentMapper = attachmentMapper;
    }

    @Override
    public void insert(MessageEntity message) {
        messageMapper.insert(message);
    }

    @Override
    public boolean completeAssistant(Long messageId, String content, String model, String tokenUsageJson,
                                    String status, Integer latencyMs, Integer ttftMs, String errorMessage) {
        // Mapper 带 WHERE status='STREAMING' 乐观校验，返回 0 表示被中断接口抢先写过
        return messageMapper.completeAssistant(messageId, content, model, tokenUsageJson,
                status, latencyMs, ttftMs, errorMessage) > 0;
    }

    @Override
    public boolean failAssistant(Long messageId, String errorMessage) {
        return messageMapper.completeAssistant(messageId, "", null, null,
                MessageStatus.FAILED, null, null, errorMessage) > 0;
    }

    @Override
    public int abortAssistantByTraceId(String traceId) {
        // 不带内容：stop 线程没有聚合缓冲，传空串走「不覆盖」分支
        return messageMapper.abortAssistantByTraceId(traceId, MessageStatus.ABORTED, "");
    }

    @Override
    public int abortAssistantByTraceId(String traceId, String partialText) {
        // 两步：先把状态收尾（幂等，可能已被 stop 线程做过），再补内容。
        // 不能合成一条 SQL —— stop 已把状态改成 ABORTED，带 STREAMING 条件会失效；
        // 而不带条件又会把 COMPLETED 的正常回答改成 ABORTED。
        messageMapper.abortAssistantByTraceId(traceId, MessageStatus.ABORTED, "");
        if (partialText == null || partialText.isEmpty()) {
            return 0;
        }
        return messageMapper.fillAbortedContent(traceId, partialText);
    }

    @Override
    public MessagePageVO pageByConversation(Long conversationId, Integer cursor, int limit) {
        long total = messageMapper.countByConversation(conversationId);
        // 多取一条用于判断「还有下一页」，但只返回 limit 条给前端
        List<MessageEntity> rows = messageMapper.selectPageByConversation(conversationId, cursor, limit + 1);

        boolean hasMore = rows.size() > limit;
        if (hasMore) {
            rows = rows.subList(0, limit);
        }

        Integer nextCursor = hasMore && !rows.isEmpty() ? rows.get(rows.size() - 1).getSeq() : null;

        // 附件一次批量取回再按 messageId 分组。
        // 逐条查会产生 N+1（一页 50 条就是 50 次往返），
        // MessageAttachmentMapper.selectByMessageIds 本来就是为这里准备的。
        Map<Long, List<MessageAttachmentVO>> attachmentsByMessage = attachmentsOf(rows);

        // summaryUntilSeq / summaryContent 传 null：本 Service 只管消息，
        // 摘要边界与正文由 Controller 补（那里已做过会话归属校验，
        // 再查一次会话表既不安全也不必要）
        return new MessagePageVO(
                rows.stream()
                        .map(row -> MessageVO.from(row,
                                attachmentsByMessage.getOrDefault(row.getId(), List.of())))
                        .toList(),
                total, nextCursor, null, null);
    }

    /** 批量取这一页消息的附件并按 messageId 分组；无消息时直接返回空，不打 DB。 */
    private Map<Long, List<MessageAttachmentVO>> attachmentsOf(List<MessageEntity> rows) {
        if (rows.isEmpty()) {
            return Map.of();
        }
        List<Long> ids = rows.stream().map(MessageEntity::getId).toList();
        return attachmentMapper.selectByMessageIds(ids).stream()
                .collect(Collectors.groupingBy(MessageAttachmentEntity::getMessageId,
                        Collectors.mapping(MessageAttachmentVO::from, Collectors.toList())));
    }

    @Override
    public List<MessageEntity> listRecentByConversation(Long conversationId, int limit) {
        if (limit <= 0) {
            // 0 轮 = 不带任何历史。此时不该打 DB（空结果集也是一次往返）
            return List.of();
        }
        return messageMapper.selectRecentByConversation(conversationId, limit);
    }

    @Override
    public List<MessageEntity> listByTraceId(String traceId) {
        return messageMapper.selectByTraceId(traceId);
    }
}