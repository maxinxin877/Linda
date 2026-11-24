package com.minicoze.server.knowledge.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.knowledge.dto.CreateKbDTO;
import com.minicoze.server.knowledge.dto.RegisterDocDTO;
import com.minicoze.server.knowledge.chunk.ChunkConfigResolver;
import com.minicoze.server.knowledge.entity.KnowledgeBaseEntity;
import com.minicoze.server.knowledge.entity.KnowledgeDocumentEntity;
import com.minicoze.server.knowledge.mapper.AgentKbBindingReadMapper;
import com.minicoze.server.knowledge.mapper.ChunkVectorMapper;
import com.minicoze.server.knowledge.mapper.KbStatsMapper;
import com.minicoze.server.knowledge.mapper.KnowledgeBaseMapper;
import com.minicoze.server.knowledge.mapper.KnowledgeChunkMapper;
import com.minicoze.server.knowledge.mapper.KnowledgeDocumentMapper;
import com.minicoze.server.knowledge.service.DocumentService;
import com.minicoze.server.knowledge.service.ModelCatalogClient;
import com.minicoze.server.knowledge.service.ParseConfigResolver;
import com.minicoze.server.knowledge.vo.RegisterDocResultVO;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * 唯一约束冲突的业务码映射回归测试。
 *
 * <p>🔴 预检（countActiveByName / findActiveByKbAndHash）都有竞态窗口，
 * 并发请求最终会撞 DB 唯一索引；不兜住就会变成 50000，
 * 契约要求：建库 → 44004，文档 → 44005 + 原 docId。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("重复键：收敛为业务码而不是 50000")
class DuplicateKeyMappingTest {

    @Mock
    private KnowledgeBaseMapper knowledgeBaseMapper;
    @Mock
    private KbStatsMapper kbStatsMapper;
    @Mock
    private KnowledgeDocumentMapper documentMapper;
    @Mock
    private KnowledgeChunkMapper chunkMapper;
    @Mock
    private ChunkVectorMapper chunkVectorMapper;
    @Mock
    private AgentKbBindingReadMapper agentKbBindingReadMapper;
    @Mock
    private ModelCatalogClient modelCatalogClient;
    @Mock
    private DocumentService documentService;
    @Mock
    private ObjectProvider<EnvEmbedder> envEmbedderProvider;
    @Mock
    private DocumentIndexJob documentIndexJob;
    @Mock
    private FileFetcher fileFetcher;

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    private void login(Long userId) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(String.valueOf(userId), null, List.of()));
    }

    private KnowledgeBaseEntity kb(Long id, Long owner) {
        KnowledgeBaseEntity kb = new KnowledgeBaseEntity();
        kb.setId(id);
        kb.setName("kb");
        kb.setStatus("ACTIVE");
        kb.setCreatedBy(owner);
        kb.setEmbeddingDim(1024);
        return kb;
    }

    // ---------- 建库重复 → 44004 ----------

    @Test
    @DisplayName("建库 insert 撞唯一索引 → 44004，不落 50000")
    void createKbDuplicateKeyMapsTo44004() {
        login(9001L);
        when(knowledgeBaseMapper.countActiveByName("kb", null)).thenReturn(0L);
        when(modelCatalogClient.requireEmbeddingModel(9L, 9001L))
                .thenReturn(new ModelCatalogClient.EmbeddingModel(9L, "m", "text-embedding-v3",
                        "dashscope", 1024, "active", "embedding", null));
        doThrow(new DuplicateKeyException("uq_kb_name_active"))
                .when(knowledgeBaseMapper).insert(any(KnowledgeBaseEntity.class));

        KnowledgeBaseServiceImpl service = new KnowledgeBaseServiceImpl(knowledgeBaseMapper, kbStatsMapper, modelCatalogClient, documentService, envEmbedderProvider);

        assertThatThrownBy(() -> service.create(new CreateKbDTO("kb", "desc", "9", null, null, null, null, null)))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.KNOWLEDGE_BASE_NAME_EXISTS));
    }

    @Test
    @DisplayName("建库 insert 撞的不是库名唯一索引 → 原样抛出（不伪装成 44004）")
    void createKbOtherUniqueViolationIsRethrown() {
        login(9001L);
        when(knowledgeBaseMapper.countActiveByName("kb", null)).thenReturn(0L);
        when(modelCatalogClient.requireEmbeddingModel(9L, 9001L))
                .thenReturn(new ModelCatalogClient.EmbeddingModel(9L, "m", "text-embedding-v3",
                        "dashscope", 1024, "active", "embedding", null));
        doThrow(new DuplicateKeyException("uq_something_else"))
                .when(knowledgeBaseMapper).insert(any(KnowledgeBaseEntity.class));

        KnowledgeBaseServiceImpl service = new KnowledgeBaseServiceImpl(knowledgeBaseMapper, kbStatsMapper, modelCatalogClient, documentService, envEmbedderProvider);

        assertThatThrownBy(() -> service.create(new CreateKbDTO("kb", "desc", "9", null, null, null, null, null)))
                .isInstanceOf(DuplicateKeyException.class);
    }

    // ---------- 文档并发登记 → 44005 幂等返回 ----------

    @Test
    @DisplayName("文档 insert 撞唯一索引 → 返回 duplicated=true 与原 docId")
    void registerDocDuplicateKeyReturnsOriginalDoc() {
        login(9001L);
        when(knowledgeBaseMapper.selectById(5L)).thenReturn(kb(5L, 9001L));
        when(fileFetcher.fetch("https://x/a.pdf"))
                .thenReturn("%PDF-1.7 hello".getBytes(StandardCharsets.ISO_8859_1));
        KnowledgeDocumentEntity existing = new KnowledgeDocumentEntity();
        existing.setId(101L);
        existing.setKbId(5L);
        existing.setOriginalName("a.pdf");
        existing.setFileType("pdf");
        existing.setFileSize(5L);
        existing.setStatus("READY");
        existing.setCreatedAt(LocalDateTime.now());
        // 预检没有命中，insert 撞索引后再查能查到并发插入的那一行
        when(documentMapper.findActiveByKbAndHash(anyLong(), anyString())).thenReturn(null, existing);
        doThrow(new DuplicateKeyException("uq_doc_kb_hash_active"))
                .when(documentMapper).insert(any(KnowledgeDocumentEntity.class));

        DocumentServiceImpl service = new DocumentServiceImpl(documentMapper, chunkMapper,
                chunkVectorMapper, knowledgeBaseMapper, agentKbBindingReadMapper, documentIndexJob, fileFetcher,
                new ChunkConfigResolver(), new ParseConfigResolver());

        RegisterDocResultVO vo = service.register(5L,
                new RegisterDocDTO("77", "a.pdf", "https://x/a.pdf", null));

        assertThat(vo.duplicated()).isTrue();
        assertThat(vo.doc().docId()).isEqualTo("101");
        verify(documentIndexJob, never()).runAsync(anyLong());
    }

    @Test
    @DisplayName("文档 insert 撞唯一索引但查不到原行 → 原样抛出（不吞异常）")
    void registerDocDuplicateKeyWithoutOriginalRowRethrows() {
        login(9001L);
        when(knowledgeBaseMapper.selectById(5L)).thenReturn(kb(5L, 9001L));
        when(fileFetcher.fetch("https://x/a.pdf"))
                .thenReturn("%PDF-1.7 hello".getBytes(StandardCharsets.ISO_8859_1));
        when(documentMapper.findActiveByKbAndHash(anyLong(), anyString())).thenReturn(null);
        doThrow(new DuplicateKeyException("uq_doc_kb_hash_active"))
                .when(documentMapper).insert(any(KnowledgeDocumentEntity.class));

        DocumentServiceImpl service = new DocumentServiceImpl(documentMapper, chunkMapper,
                chunkVectorMapper, knowledgeBaseMapper, agentKbBindingReadMapper, documentIndexJob, fileFetcher,
                new ChunkConfigResolver(), new ParseConfigResolver());

        assertThatThrownBy(() -> service.register(5L,
                new RegisterDocDTO("77", "a.pdf", "https://x/a.pdf", null)))
                .isInstanceOf(DuplicateKeyException.class);
        verify(documentIndexJob, never()).runAsync(anyLong());
    }

}
