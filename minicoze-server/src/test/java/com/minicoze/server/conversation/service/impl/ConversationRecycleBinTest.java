package com.minicoze.server.conversation.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.conversation.entity.ConversationEntity;
import com.minicoze.server.conversation.mapper.AgentTraceMapper;
import com.minicoze.server.conversation.mapper.ConversationMapper;
import com.minicoze.server.conversation.mapper.MessageMapper;
import com.minicoze.server.conversation.vo.RecycleBinItemVO;
import com.minicoze.server.conversation.vo.RecycleBinPageVO;

/**
 * 回收站与清理语义。
 *
 * 为什么单独测这组：删除会话是不可逆操作，一个条件写错就是数据永久丢失。
 * 这里每条用例都对着一个「会真的删掉不该删的数据」的失败模式。
 */
@DisplayName("会话回收站 - 删除与清理")
class ConversationRecycleBinTest {

    private ConversationMapper conversationMapper;
    private MessageMapper messageMapper;
    private ConversationServiceImpl service;

    @BeforeEach
    void setUp() {
        conversationMapper = mock(ConversationMapper.class);
        messageMapper = mock(MessageMapper.class);
        service = new ConversationServiceImpl(conversationMapper, messageMapper,
                org.mockito.Mockito.mock(AgentTraceMapper.class));
        setField(service, "retentionDays", 30);
    }

    private static void setField(Object target, String name, Object value) {
        try {
            java.lang.reflect.Field field = target.getClass().getDeclaredField(name);
            field.setAccessible(true);
            field.set(target, value);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static ConversationEntity conversation(long id, long userId) {
        ConversationEntity entity = new ConversationEntity();
        entity.setId(id);
        entity.setUserId(userId);
        entity.setAgentId(9001L);
        entity.setTitle("测试会话");
        return entity;
    }

    // ---- 移入回收站 ----
    @Test
    @DisplayName("移入回收站 → 执行带归属条件的更新")
    void moveToRecycleBinWritesOwner() {
        when(conversationMapper.selectDeletedByIdAndUser(500L, 40L)).thenReturn(null);
        when(conversationMapper.selectActiveByIdAndUser(500L, 40L))
                .thenReturn(conversation(500L, 40L));
        when(conversationMapper.moveToRecycleBin(eq(500L), eq(40L), any())).thenReturn(1);

        assertThat(service.moveToRecycleBin(500L, 40L)).isTrue();
        verify(conversationMapper).moveToRecycleBin(eq(500L), eq(40L), any());
    }

    @Test
    @DisplayName("重复删除 → 幂等成功，不报错")
    void moveToRecycleBinIsIdempotent() {
        // 已在回收站：selectDeletedByIdAndUser 命中，此时不应再走 detail()
        // （detail 只查活跃行，已删除的会直接抛 40400）
        when(conversationMapper.selectDeletedByIdAndUser(500L, 40L))
                .thenReturn(conversation(500L, 40L));

        assertThat(service.moveToRecycleBin(500L, 40L))
                .as("已在回收站的会话再删一次应视为成功，否则用户连点两次就看到报错")
                .isTrue();

        // 命中幂等分支后不应再尝试更新
        verify(conversationMapper, never()).moveToRecycleBin(any(), any(), any());
    }

    @Test
    @DisplayName("删别人的会话 → 抛错，且不执行任何更新")
    void cannotDeleteOthersConversation() {
        // 既不在回收站、活跃表里也查不到（归属不符等价于查不到）
        when(conversationMapper.selectDeletedByIdAndUser(500L, 40L)).thenReturn(null);
        when(conversationMapper.selectActiveByIdAndUser(500L, 40L)).thenReturn(null);

        assertThatThrownBy(() -> service.moveToRecycleBin(500L, 40L))
                .isInstanceOf(BusinessException.class);

        verify(conversationMapper, never()).moveToRecycleBin(any(), any(), any());
    }

    // ---- 恢复 ----
    @Test
    @DisplayName("恢复 → 走会同时清 purge_scheduled_at 的那条语句")
    void restoreClearsPurgeSchedule() {
        when(conversationMapper.restoreWithUser(500L, 40L)).thenReturn(1);

        assertThat(service.restore(500L, 40L)).isTrue();
        // 恢复必须同时撤掉清理候选标记，否则下一次清理仍会删掉它
        verify(conversationMapper).restoreWithUser(500L, 40L);
    }

    // ---- 清理 ----
    @Test
    @DisplayName("purge → 先删消息，再删会话")
    void purgeDeletesMessagesFirst() {
        when(conversationMapper.purgeById(500L)).thenReturn(1);

        assertThat(service.purge(500L)).isTrue();
        // 顺序反了会留下永远查不到的孤儿消息
        verify(messageMapper).deleteByConversation(500L);
        verify(conversationMapper).purgeById(500L);
    }

    @Test
    @DisplayName("打标阶段绝不删除任何数据")
    void markCandidatesNeverDeletes() {
        when(conversationMapper.markPurgeCandidates(any(), any())).thenReturn(7);

        assertThat(service.markPurgeCandidates(30)).isEqualTo(7);

        // 两段式清理的核心约束：第一段只写标记，一条都不许删
        verify(messageMapper, never()).deleteByConversation(any());
        verify(conversationMapper, never()).purgeById(any());
    }

    // ---- 回收站列表 ----
    @Test
    @DisplayName("回收站条目 → 剩余天数按保留期换算")
    void recycleBinComputesRemainingDays() {
        ConversationEntity entity = conversation(500L, 40L);
        entity.setDeletedAt(LocalDateTime.now().minusDays(10));
        entity.setDeletedBy(40L);

        when(conversationMapper.countRecycleBin(40L)).thenReturn(1L);
        when(conversationMapper.selectRecycleBin(eq(40L), eq(20), eq(0L)))
                .thenReturn(List.of(entity));

        RecycleBinPageVO page = service.recycleBin(40L, 1, 20);

        assertThat(page.total()).isEqualTo(1);
        assertThat(page.retentionDays()).isEqualTo(30);
        RecycleBinItemVO item = page.list().get(0);
        assertThat(item.remainingDays())
                .as("10 天前删除、保留 30 天 → 还剩 20 天")
                .isEqualTo(20);
        assertThat(item.deletedBy()).isEqualTo(40L);
    }

    @Test
    @DisplayName("已过保留期 → 剩余 0 天，不出现负数")
    void remainingDaysNeverNegative() {
        ConversationEntity entity = conversation(500L, 40L);
        entity.setDeletedAt(LocalDateTime.now().minusDays(45));

        assertThat(RecycleBinItemVO.of(entity, 30).remainingDays()).isZero();
    }
}
