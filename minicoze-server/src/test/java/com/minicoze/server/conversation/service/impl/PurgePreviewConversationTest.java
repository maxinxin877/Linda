package com.minicoze.server.conversation.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.minicoze.server.conversation.entity.ConversationEntity;
import com.minicoze.server.conversation.mapper.AgentTraceMapper;
import com.minicoze.server.conversation.mapper.ConversationMapper;
import com.minicoze.server.conversation.mapper.MessageMapper;

/**
 * 预览会话彻底删除的边界测试。
 *
 * 为什么这个必须测：这是**物理删除**，删了恢复不了，也没有回收站兜底。
 * 一旦条件写松（漏了 is_preview 判断），用户点一次「清空」就能把自己
 * 的正式会话删掉。
 *
 * 这里覆盖的是 Service 层的判断；SQL 层的 is_preview 条件另有一道防线，
 * 两者都不能少 —— 这里挡住正常路径，SQL 条件挡住「上层逻辑写错」。
 */
@DisplayName("预览会话彻底删除")
class PurgePreviewConversationTest {

    private ConversationMapper conversationMapper;
    private MessageMapper messageMapper;
    private AgentTraceMapper agentTraceMapper;
    private ConversationServiceImpl service;

    @BeforeEach
    void setUp() {
        conversationMapper = org.mockito.Mockito.mock(ConversationMapper.class);
        messageMapper = org.mockito.Mockito.mock(MessageMapper.class);
        agentTraceMapper = org.mockito.Mockito.mock(AgentTraceMapper.class);
        service = new ConversationServiceImpl(conversationMapper, messageMapper, agentTraceMapper);
    }

    private static ConversationEntity conversation(Long id, boolean preview) {
        ConversationEntity entity = new ConversationEntity();
        entity.setId(id);
        entity.setIsPreview(preview);
        return entity;
    }

    @Test
    @DisplayName("预览会话：先删消息再删会话，两者都发生")
    void purgesMessagesThenConversation() {
        when(conversationMapper.selectActiveByIdAndUser(7L, 43L))
                .thenReturn(conversation(7L, true));
        when(conversationMapper.purgePreviewById(7L, 43L)).thenReturn(1);

        assertThat(service.purgePreviewConversation(7L, 43L)).isTrue();

        // 链路必须在会话之前删：deleteByPreviewConversation 的 SQL 靠 EXISTS
        // 子查询判断「这确实是一条预览会话」，会话先没了这一条就查不到，
        // 会静默删 0 条 —— 表现为「会话删了，链路页还留着记录」。
        verify(agentTraceMapper).deleteByPreviewConversation(7L);
        // 消息也必须在会话之前删：反过来消息按 conversation_id 再也定位不到
        verify(messageMapper).deleteByConversation(7L);
        verify(conversationMapper).purgePreviewById(7L, 43L);
    }

    @Test
    @DisplayName("正式会话：一条都不删（这是数据安全的底线）")
    void refusesNormalConversation() {
        when(conversationMapper.selectActiveByIdAndUser(7L, 43L))
                .thenReturn(conversation(7L, false));

        assertThat(service.purgePreviewConversation(7L, 43L)).isFalse();

        verify(agentTraceMapper, never()).deleteByPreviewConversation(anyLong());
        verify(messageMapper, never()).deleteByConversation(anyLong());
        verify(conversationMapper, never()).purgePreviewById(anyLong(), anyLong());
    }

    @Test
    @DisplayName("会话不存在或不属于本人：什么都不删，返回 false")
    void refusesMissingConversation() {
        when(conversationMapper.selectActiveByIdAndUser(7L, 43L)).thenReturn(null);

        assertThat(service.purgePreviewConversation(7L, 43L)).isFalse();

        verify(agentTraceMapper, never()).deleteByPreviewConversation(anyLong());
        verify(messageMapper, never()).deleteByConversation(anyLong());
        verify(conversationMapper, never()).purgePreviewById(anyLong(), anyLong());
    }

    @Test
    @DisplayName("isPreview 为 null（历史数据）按正式会话处理，不删")
    void nullPreviewFlagIsTreatedAsNormal() {
        ConversationEntity entity = new ConversationEntity();
        entity.setId(7L);
        entity.setIsPreview(null);
        when(conversationMapper.selectActiveByIdAndUser(7L, 43L)).thenReturn(entity);

        assertThat(service.purgePreviewConversation(7L, 43L)).isFalse();

        verify(messageMapper, never()).deleteByConversation(anyLong());
    }

    @Test
    @DisplayName("参数为 null 时直接返回 false，不触发任何删除")
    void nullArgumentsRejected() {
        assertThat(service.purgePreviewConversation(null, 43L)).isFalse();
        assertThat(service.purgePreviewConversation(7L, null)).isFalse();

        verify(conversationMapper, never()).selectActiveByIdAndUser(any(), any());
    }

    @Test
    @DisplayName("删除顺序：链路 -> 消息 -> 会话（顺序错了链路会静默残留）")
    void deletesTraceBeforeConversation() {
        when(conversationMapper.selectActiveByIdAndUser(7L, 43L))
                .thenReturn(conversation(7L, true));
        when(conversationMapper.purgePreviewById(7L, 43L)).thenReturn(1);

        service.purgePreviewConversation(7L, 43L);

        var inOrder = org.mockito.Mockito.inOrder(
                agentTraceMapper, messageMapper, conversationMapper);
        inOrder.verify(agentTraceMapper).deleteByPreviewConversation(7L);
        inOrder.verify(messageMapper).deleteByConversation(7L);
        inOrder.verify(conversationMapper).purgePreviewById(7L, 43L);
    }

    @Test
    @DisplayName("SQL 条件挡得住：并发下会话被改回正式，DELETE 影响 0 行则返回 false")
    void concurrentChangeReportedAsFailure() {
        when(conversationMapper.selectActiveByIdAndUser(7L, 43L))
                .thenReturn(conversation(7L, true));
        // 模拟：校验通过后、DELETE 执行前，这条记录被改成了正式会话
        when(conversationMapper.purgePreviewById(7L, 43L)).thenReturn(0);

        assertThat(service.purgePreviewConversation(7L, 43L)).isFalse();
    }
}
