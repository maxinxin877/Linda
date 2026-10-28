package com.minicoze.server.knowledge.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import org.mockito.ArgumentMatchers;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.knowledge.entity.KnowledgeBaseEntity;
import com.minicoze.server.knowledge.entity.KnowledgeChunkEntity;
import com.minicoze.server.knowledge.entity.KnowledgeDocumentEntity;
import com.minicoze.server.knowledge.mapper.KnowledgeBaseMapper;
import com.minicoze.server.knowledge.mapper.KnowledgeChunkMapper;
import com.minicoze.server.knowledge.mapper.KnowledgeDocumentMapper;
import com.minicoze.server.knowledge.vo.ChunkVO;
import com.minicoze.server.knowledge.vo.PageVO;
import com.minicoze.server.security.JwtAuthenticationFilter;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * 切片列表（GET /documents/{docId}/chunks）的知识库归属校验。
 *
 * <p>🔴 切片接口返回切片全文：少了归属校验，用户 B 就能直接读到用户 A 文档的正文。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("切片列表的知识库归属校验")
class ChunkOwnershipTest {

    private static final long DOC_ID = 7001L;
    private static final long KB_ID = 9001L;
    private static final long OWNER_ID = 1001L;
    private static final long OTHER_USER_ID = 2002L;

    @Mock
    private KnowledgeChunkMapper chunkMapper;
    @Mock
    private KnowledgeDocumentMapper documentMapper;
    @Mock
    private KnowledgeBaseMapper knowledgeBaseMapper;

    private ChunkServiceImpl service() {
        return new ChunkServiceImpl(chunkMapper, documentMapper, knowledgeBaseMapper);
    }

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    /** 用户通道：principal 为 userId 字符串 */
    private void loginUser(long userId) {
        var auth = new UsernamePasswordAuthenticationToken(
                String.valueOf(userId), null, List.of(new SimpleGrantedAuthority("ROLE_USER")));
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    /** 内部服务通道：principal 为固定服务标识（与 JwtAuthenticationFilter 一致） */
    private void loginInternalService() {
        var auth = new UsernamePasswordAuthenticationToken(
                JwtAuthenticationFilter.SERVICE_PRINCIPAL, null,
                List.of(new SimpleGrantedAuthority("ROLE_INTERNAL_SERVICE")));
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    private KnowledgeDocumentEntity doc() {
        KnowledgeDocumentEntity doc = new KnowledgeDocumentEntity();
        doc.setId(DOC_ID);
        doc.setKbId(KB_ID);
        doc.setOriginalName("制度.pdf");
        doc.setStatus("READY");
        doc.setCreatedBy(OWNER_ID);
        return doc;
    }

    private KnowledgeBaseEntity kb(Long createdBy) {
        KnowledgeBaseEntity kb = new KnowledgeBaseEntity();
        kb.setId(KB_ID);
        kb.setName("测试库");
        kb.setStatus("ACTIVE");
        kb.setCreatedBy(createdBy);
        return kb;
    }

    /** 下游桩：切片分页命中一条 */
    private void stubOneChunk() {
        KnowledgeChunkEntity chunk = new KnowledgeChunkEntity();
        chunk.setId(3001L);
        chunk.setDocumentId(DOC_ID);
        chunk.setKbId(KB_ID);
        chunk.setChunkOrd(0);
        chunk.setContent("切片正文");
        chunk.setCharCount(4);
        chunk.setEnabled(true);
        Page<KnowledgeChunkEntity> result = new Page<>(1, 20);
        result.setTotal(1);
        result.setRecords(List.of(chunk));
        doReturn(result).when(chunkMapper).selectPage(
                ArgumentMatchers.<Page<KnowledgeChunkEntity>>any(),
                ArgumentMatchers.<Wrapper<KnowledgeChunkEntity>>any());
    }

    @Test
    @DisplayName("用户通道读他人库的切片 → 40400，且不返回任何切片")
    void userReadingOthersChunksIsRejected() {
        loginUser(OWNER_ID);
        when(documentMapper.selectById(DOC_ID)).thenReturn(doc());
        when(knowledgeBaseMapper.selectById(KB_ID)).thenReturn(kb(OTHER_USER_ID));

        assertThatThrownBy(() -> service().listByDocument(String.valueOf(DOC_ID), 1, 20))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.NOT_FOUND);

        // 归属不通过时绝不能去查切片
        verify(chunkMapper, never()).selectPage(
                ArgumentMatchers.<Page<KnowledgeChunkEntity>>any(),
                ArgumentMatchers.<Wrapper<KnowledgeChunkEntity>>any());
    }

    @Test
    @DisplayName("用户通道读自己的切片 → 正常返回")
    void userReadingOwnChunksPasses() {
        loginUser(OWNER_ID);
        when(documentMapper.selectById(DOC_ID)).thenReturn(doc());
        when(knowledgeBaseMapper.selectById(KB_ID)).thenReturn(kb(OWNER_ID));
        stubOneChunk();

        PageVO<ChunkVO> result = service().listByDocument(String.valueOf(DOC_ID), 1, 20);

        assertThat(result.total()).isEqualTo(1L);
        assertThat(result.list()).hasSize(1);
        assertThat(result.list().get(0).content()).isEqualTo("切片正文");
    }

    @Test
    @DisplayName("内部服务通道 → 豁免归属校验")
    void internalServiceChannelIsExempt() {
        loginInternalService();
        when(documentMapper.selectById(DOC_ID)).thenReturn(doc());
        when(knowledgeBaseMapper.selectById(KB_ID)).thenReturn(kb(OTHER_USER_ID));
        stubOneChunk();

        PageVO<ChunkVO> result = service().listByDocument(String.valueOf(DOC_ID), 1, 20);

        assertThat(result.list()).hasSize(1);
    }

    @Test
    @DisplayName("文档不存在 → 40400")
    void missingDocumentIsNotFound() {
        loginUser(OWNER_ID);
        when(documentMapper.selectById(DOC_ID)).thenReturn(null);

        assertThatThrownBy(() -> service().listByDocument(String.valueOf(DOC_ID), 1, 20))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.NOT_FOUND);
    }

    @Test
    @DisplayName("文档已软删 → 40400")
    void deletedDocumentIsNotFound() {
        loginUser(OWNER_ID);
        KnowledgeDocumentEntity deleted = doc();
        deleted.setDeletedAt(java.time.LocalDateTime.now());
        when(documentMapper.selectById(DOC_ID)).thenReturn(deleted);

        assertThatThrownBy(() -> service().listByDocument(String.valueOf(DOC_ID), 1, 20))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.NOT_FOUND);
    }

    @Test
    @DisplayName("库不存在 → 40400（不区分「不存在」与「别人的」）")
    void missingKbIsNotFound() {
        loginUser(OWNER_ID);
        when(documentMapper.selectById(DOC_ID)).thenReturn(doc());
        when(knowledgeBaseMapper.selectById(KB_ID)).thenReturn(null);

        assertThatThrownBy(() -> service().listByDocument(String.valueOf(DOC_ID), 1, 20))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.NOT_FOUND);
    }

    @Test
    @DisplayName("库已停用 → 40400")
    void disabledKbIsNotFound() {
        loginUser(OWNER_ID);
        when(documentMapper.selectById(DOC_ID)).thenReturn(doc());
        KnowledgeBaseEntity disabled = kb(OWNER_ID);
        disabled.setStatus("DISABLED");
        when(knowledgeBaseMapper.selectById(KB_ID)).thenReturn(disabled);

        assertThatThrownBy(() -> service().listByDocument(String.valueOf(DOC_ID), 1, 20))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.NOT_FOUND);
    }

    @Test
    @DisplayName("未登录 → 401，且不查文档（不泄露文档是否存在）")
    void anonymousGetsUnauthorized() {
        assertThatThrownBy(() -> service().listByDocument(String.valueOf(DOC_ID), 1, 20))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.UNAUTHORIZED);
        verify(documentMapper, never()).selectById(any());
    }
}
