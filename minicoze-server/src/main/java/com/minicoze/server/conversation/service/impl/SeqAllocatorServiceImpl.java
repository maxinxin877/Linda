package com.minicoze.server.conversation.service.impl;

import java.util.List;
import java.util.stream.IntStream;

import org.springframework.stereotype.Service;

import com.minicoze.server.conversation.mapper.MessageMapper;
import com.minicoze.server.conversation.service.SeqAllocatorService;

/** {@link SeqAllocatorService} 实现。 */
@Service
public class SeqAllocatorServiceImpl implements SeqAllocatorService {

    private final MessageMapper messageMapper;

    public SeqAllocatorServiceImpl(MessageMapper messageMapper) {
        this.messageMapper = messageMapper;
    }

    @Override
    public List<Integer> nextSeqs(Long conversationId, int count) {
        if (count <= 0) {
            return List.of();
        }
        // 首次调用时 MAX 为 NULL，SQL 里的 COALESCE 兜成 0，故首条消息 seq=1
        int max = messageMapper.selectMaxSeq(conversationId);
        return IntStream.rangeClosed(1, count).map(i -> max + i).boxed().toList();
    }
}