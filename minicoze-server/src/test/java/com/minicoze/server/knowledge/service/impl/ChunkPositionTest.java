package com.minicoze.server.knowledge.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.knowledge.entity.KnowledgeBaseEntity;
import com.minicoze.server.knowledge.entity.KnowledgeChunkEntity;
import com.minicoze.server.knowledge.entity.KnowledgeDocumentEntity;
import com.minicoze.server.knowledge.mapper.KnowledgeBaseMapper;
import com.minicoze.server.knowledge.mapper.KnowledgeChunkMapper;
import com.minicoze.server.knowledge.mapper.KnowledgeDocumentMapper;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

/** 定位必须按活跃切片排名，且不能泄露他人文档中的切片位置。 */
@ExtendWith(MockitoExtension.class)
class ChunkPositionTest {

    @Mock private KnowledgeChunkMapper chunkMapper;
    @Mock private KnowledgeDocumentMapper documentMapper;
    @Mock private KnowledgeBaseMapper knowledgeBaseMapper;

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    private ChunkServiceImpl service() {
        return new ChunkServiceImpl(chunkMapper, documentMapper, knowledgeBaseMapper);
    }

    private void login(long userId) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(String.valueOf(userId), null, List.of()));
    }

    private void visibleDocument(long ownerId) {
        login(100L);
        KnowledgeDocumentEntity doc = new KnowledgeDocumentEntity();
        doc.setId(10L);
        doc.setKbId(20L);
        when(documentMapper.selectById(10L)).thenReturn(doc);
        KnowledgeBaseEntity kb = new KnowledgeBaseEntity();
        kb.setId(20L);
        kb.setStatus("ACTIVE");
        kb.setCreatedBy(ownerId);
        when(knowledgeBaseMapper.selectById(20L)).thenReturn(kb);
    }

    @Test
    void oneHundredAndFirstActiveChunkIsOnPageEleven() {
        visibleDocument(100L);
        KnowledgeChunkEntity target = new KnowledgeChunkEntity();
        target.setId(101L);
        target.setDocumentId(10L);
        target.setChunkOrd(100);
        when(chunkMapper.selectById(101L)).thenReturn(target);
        when(chunkMapper.countActiveBeforeOrd(10L, 100)).thenReturn(100L);

        var position = service().position(10L, 101L, 10);

        assertThat(position.page()).isEqualTo(11);
        assertThat(position.chunkOrd()).isEqualTo(100);
    }

    @Test
    void softDeletedEarlierChunksDoNotShiftPageCalculation() {
        visibleDocument(100L);
        KnowledgeChunkEntity target = new KnowledgeChunkEntity();
        target.setId(102L);
        target.setDocumentId(10L);
        target.setChunkOrd(120);
        when(chunkMapper.selectById(102L)).thenReturn(target);
        when(chunkMapper.countActiveBeforeOrd(10L, 120)).thenReturn(99L);

        assertThat(service().position(10L, 102L, 10).page()).isEqualTo(10);
    }

    @Test
    void otherOwnerCannotReadPosition() {
        visibleDocument(200L);

        assertThatThrownBy(() -> service().position(10L, 101L, 10))
                .isInstanceOf(BusinessException.class)
                .satisfies(error -> assertThat(((BusinessException) error).getErrorCode())
                        .isEqualTo(ErrorCode.NOT_FOUND));
        verify(chunkMapper, never()).selectById(101L);
    }

    @Test
    void deletedOrWrongDocumentChunkIsNotFound() {
        visibleDocument(100L);
        KnowledgeChunkEntity target = new KnowledgeChunkEntity();
        target.setId(101L);
        target.setDocumentId(11L);
        when(chunkMapper.selectById(101L)).thenReturn(target);
        assertThatThrownBy(() -> service().position(10L, 101L, 10))
                .isInstanceOf(BusinessException.class)
                .satisfies(error -> assertThat(((BusinessException) error).getErrorCode())
                        .isEqualTo(ErrorCode.NOT_FOUND));

        target.setDocumentId(10L);
        target.setDeletedAt(LocalDateTime.now());
        assertThatThrownBy(() -> service().position(10L, 101L, 10))
                .isInstanceOf(BusinessException.class)
                .satisfies(error -> assertThat(((BusinessException) error).getErrorCode())
                        .isEqualTo(ErrorCode.NOT_FOUND));
    }

    @Test
    void invalidPageSizeIsRejectedBeforeChunkLookup() {
        visibleDocument(100L);
        assertThatThrownBy(() -> service().position(10L, 101L, 101))
                .isInstanceOf(BusinessException.class)
                .satisfies(error -> assertThat(((BusinessException) error).getErrorCode())
                        .isEqualTo(ErrorCode.PARAM_INVALID));
        verify(chunkMapper, never()).selectById(101L);
    }
}
