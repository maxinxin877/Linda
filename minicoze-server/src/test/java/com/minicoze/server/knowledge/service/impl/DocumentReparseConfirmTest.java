package com.minicoze.server.knowledge.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.knowledge.chunk.ChunkConfigResolver;
import com.minicoze.server.knowledge.entity.KnowledgeBaseEntity;
import com.minicoze.server.knowledge.entity.KnowledgeDocumentEntity;
import com.minicoze.server.knowledge.mapper.AgentKbBindingReadMapper;
import com.minicoze.server.knowledge.mapper.ChunkVectorMapper;
import com.minicoze.server.knowledge.mapper.KnowledgeBaseMapper;
import com.minicoze.server.knowledge.mapper.KnowledgeChunkMapper;
import com.minicoze.server.knowledge.mapper.KnowledgeDocumentMapper;
import com.minicoze.server.knowledge.service.ParseConfigResolver;
import com.minicoze.server.knowledge.vo.IndexStatusVO;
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
 * reparse 放开到 READY 的「显式确认」契约。
 *
 * 为什么要有 confirmOverwrite：READY 文档的切片可能被人手工编辑过
 * （ChunkManagePage 可以改内容、改启用状态）。重建索引 = 物理删掉全部切片重来，
 * 手工编辑会无声消失。语义上这是「覆盖用户已编辑内容」，必须由用户显式确认，
 * 不能由后端替用户决定。
 *
 * 为什么 FAILED 不需要确认：FAILED 文档本来就没有可用切片，重建不丢任何东西。
 *
 * 为什么 PARSING/CHUNKING/EMBEDDING 仍然拒绝：Job 在途，
 * 手工插入会撞唯一索引（uq_chunk_doc_ord）。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("reparse 的 confirmOverwrite 契约")
class DocumentReparseConfirmTest {

    private static final long DOC_ID = 7101L;
    private static final long KB_ID = 9101L;
    private static final long OWNER_ID = 1101L;

    @Mock
    private KnowledgeDocumentMapper documentMapper;
    @Mock
    private KnowledgeChunkMapper chunkMapper;
    @Mock
    private ChunkVectorMapper chunkVectorMapper;
    @Mock
    private KnowledgeBaseMapper knowledgeBaseMapper;
    @Mock
    private AgentKbBindingReadMapper agentKbBindingReadMapper;
    @Mock
    private DocumentIndexJob documentIndexJob;
    @Mock
    private FileFetcher fileFetcher;

    private DocumentServiceImpl service() {
        return new DocumentServiceImpl(documentMapper, chunkMapper, chunkVectorMapper,
                knowledgeBaseMapper, agentKbBindingReadMapper, documentIndexJob, fileFetcher,
                new ChunkConfigResolver(), new ParseConfigResolver());
    }

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    private void loginOwner() {
        var auth = new UsernamePasswordAuthenticationToken(
                String.valueOf(OWNER_ID), null, List.of(new SimpleGrantedAuthority("ROLE_USER")));
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    /** 造一篇属于当前用户的文档，状态由参数决定 */
    private KnowledgeDocumentEntity doc(String status) {
        KnowledgeDocumentEntity doc = new KnowledgeDocumentEntity();
        doc.setId(DOC_ID);
        doc.setKbId(KB_ID);
        doc.setOriginalName("a.txt");
        doc.setStatus(status);
        doc.setTotalChunks(3);
        doc.setCreatedBy(OWNER_ID);
        return doc;
    }

    /** 归属校验要过的知识库 */
    private void mockVisibleKb() {
        KnowledgeBaseEntity kb = new KnowledgeBaseEntity();
        kb.setId(KB_ID);
        kb.setStatus("ACTIVE");
        kb.setCreatedBy(OWNER_ID);
        when(knowledgeBaseMapper.selectById(KB_ID)).thenReturn(kb);
    }

    @Test
    @DisplayName("READY 文档不带 confirmOverwrite → 44002，且不动任何数据")
    void readyWithoutConfirmRejected() {
        loginOwner();
        when(documentMapper.selectById(DOC_ID)).thenReturn(doc("READY"));
        mockVisibleKb();

        assertThatThrownBy(() -> service().reparse(DOC_ID, false, null))
                .isInstanceOf(BusinessException.class)
                .satisfies(e -> assertThat(((BusinessException) e).getCode())
                        .isEqualTo(ErrorCode.DOCUMENT_STATUS_ILLEGAL.getCode()));

        // 被拒时绝不能已经删了切片 —— 否则「拒绝」只是嘴上说说
        verify(chunkMapper, never()).physicalDeleteByDocument(any());
        verify(chunkVectorMapper, never()).physicalDeleteByDocument(any());
        verify(documentIndexJob, never()).runAsync(any());
    }

    @Test
    @DisplayName("READY 文档带 confirmOverwrite=true → 重建（清切片+向量+投递 Job）")
    void readyWithConfirmRebuilds() {
        loginOwner();
        when(documentMapper.selectById(DOC_ID)).thenReturn(doc("READY"));
        mockVisibleKb();

        IndexStatusVO status = service().reparse(DOC_ID, true, null);

        assertThat(status).isNotNull();
        verify(chunkVectorMapper).physicalDeleteByDocument(DOC_ID);
        verify(chunkMapper).physicalDeleteByDocument(DOC_ID);
        verify(documentIndexJob).runAsync(DOC_ID);
    }

    @Test
    @DisplayName("FAILED 文档不需要确认，直接重建")
    void failedNeedsNoConfirm() {
        loginOwner();
        when(documentMapper.selectById(DOC_ID)).thenReturn(doc("FAILED"));
        mockVisibleKb();

        IndexStatusVO status = service().reparse(DOC_ID, false, null);

        assertThat(status).isNotNull();
        verify(chunkMapper).physicalDeleteByDocument(DOC_ID);
        verify(documentIndexJob).runAsync(DOC_ID);
    }

    @Test
    @DisplayName("PARSING（Job 在途）即使带确认也拒绝 → 44002")
    void parsingStillRejected() {
        loginOwner();
        when(documentMapper.selectById(DOC_ID)).thenReturn(doc("PARSING"));
        mockVisibleKb();

        assertThatThrownBy(() -> service().reparse(DOC_ID, true, null))
                .isInstanceOf(BusinessException.class)
                .satisfies(e -> assertThat(((BusinessException) e).getCode())
                        .isEqualTo(ErrorCode.DOCUMENT_STATUS_ILLEGAL.getCode()));

        verify(chunkMapper, never()).physicalDeleteByDocument(any());
        verify(documentIndexJob, never()).runAsync(any());
    }

    @Test
    @DisplayName("批量重解析：READY 文档带 confirmOverwrite=true 才重建")
    void batchReparseWithConfirmRebuildsReady() {
        loginOwner();
        when(documentMapper.selectById(DOC_ID)).thenReturn(doc("READY"));
        mockVisibleKb();
        when(documentMapper.selectList(any())).thenReturn(List.of(doc("READY")));

        var result = service().batchReparse(KB_ID, List.of(String.valueOf(DOC_ID)), true, null);

        assertThat(result.succeeded()).isEqualTo(1);
        assertThat(result.failed()).isZero();
        verify(documentIndexJob).runAsync(eq(DOC_ID));
    }

    @Test
    @DisplayName("批量重解析：READY 文档不带 confirmOverwrite → 逐条失败 44002，不重建")
    void batchReparseWithoutConfirmFailsForReady() {
        loginOwner();
        when(documentMapper.selectById(DOC_ID)).thenReturn(doc("READY"));
        mockVisibleKb();
        when(documentMapper.selectList(any())).thenReturn(List.of(doc("READY")));

        var result = service().batchReparse(KB_ID, List.of(String.valueOf(DOC_ID)), false, null);

        assertThat(result.succeeded()).isZero();
        assertThat(result.failed()).isEqualTo(1);
        assertThat(result.items().get(0).code())
                .isEqualTo(ErrorCode.DOCUMENT_STATUS_ILLEGAL.getCode());
        // 拒绝就是拒绝，不能已经把切片删了
        verify(chunkMapper, never()).physicalDeleteByDocument(any());
        verify(documentIndexJob, never()).runAsync(any());
    }
}
