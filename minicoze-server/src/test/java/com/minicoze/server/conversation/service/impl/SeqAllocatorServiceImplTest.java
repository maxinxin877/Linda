package com.minicoze.server.conversation.service.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.minicoze.server.conversation.mapper.MessageMapper;

/**
 * {@link SeqAllocatorServiceImpl} 测试。
 *
 * 🔴 重点防「同一次发送自撞号」：分两次调 nextSeq 时，两次 SELECT MAX(seq)
 * 可能拿到同一个值，导致 user 消息与 assistant 占位 seq 相同、顺序颠倒。
 */
@ExtendWith(MockitoExtension.class)
class SeqAllocatorServiceImplTest {

    @Mock
    private MessageMapper messageMapper;

    @InjectMocks
    private SeqAllocatorServiceImpl service;

    @Test
    @DisplayName("🔴 一次分配多个：只查一次库，返回连续递增的 seq")
    void allocatesConsecutiveSeqsWithSingleQuery() {
        when(messageMapper.selectMaxSeq(1001L)).thenReturn(5);

        List<Integer> seqs = service.nextSeqs(1001L, 2);

        assertEquals(List.of(6, 7), seqs);
        verify(messageMapper, org.mockito.Mockito.times(1)).selectMaxSeq(1001L);
    }

    @Test
    @DisplayName("🔴 分配的两个 seq 绝不相同（防自撞号）")
    void allocatedSeqsAreDistinct() {
        when(messageMapper.selectMaxSeq(1001L)).thenReturn(5);

        List<Integer> seqs = service.nextSeqs(1001L, 2);

        assertEquals(2, seqs.size());
        assertTrue(seqs.get(0) != seqs.get(1),
                "两个 seq 不能相同：" + seqs);
    }

    @Test
    @DisplayName("空会话（MAX 为 0）→ 首条消息 seq=1")
    void firstSeqStartsFromOne() {
        when(messageMapper.selectMaxSeq(1001L)).thenReturn(0);

        assertEquals(List.of(1, 2), service.nextSeqs(1001L, 2));
    }

    @Test
    @DisplayName("count<=0 返回空列表且不查库")
    void nonPositiveCountReturnsEmpty() {
        assertTrue(service.nextSeqs(1001L, 0).isEmpty());
        assertTrue(service.nextSeqs(1001L, -1).isEmpty());
        verify(messageMapper, org.mockito.Mockito.never()).selectMaxSeq(1001L);
    }

    @Test
    @DisplayName("分配 3 个时也是连续的")
    void allocatesThreeConsecutiveSeqs() {
        when(messageMapper.selectMaxSeq(1001L)).thenReturn(10);

        assertEquals(List.of(11, 12, 13), service.nextSeqs(1001L, 3));
    }
}