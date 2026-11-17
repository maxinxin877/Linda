package com.minicoze.server.knowledge.service.impl;

import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.minicoze.server.knowledge.chunk.ChunkConfigResolver;
import com.minicoze.server.knowledge.entity.KnowledgeBaseEntity;
import com.minicoze.server.knowledge.entity.KnowledgeDocumentEntity;
import com.minicoze.server.knowledge.mapper.AgentKbBindingReadMapper;
import com.minicoze.server.knowledge.mapper.ChunkVectorMapper;
import com.minicoze.server.knowledge.mapper.KnowledgeBaseMapper;
import com.minicoze.server.knowledge.mapper.KnowledgeChunkMapper;
import com.minicoze.server.knowledge.mapper.KnowledgeDocumentMapper;
import com.minicoze.server.knowledge.service.ParseConfigResolver;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * 删除文档时的 document_count 计数回归测试。
 *
 * <p>knowledge_base.document_count 只统计 READY 文档，因此只有 READY 文档被删才 -1；
 * 删 FAILED / UPLOADED / PARSING 等文档时若也 -1，计数就会越删越不准。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("删除文档：只有 READY 文档才递减 document_count")
class DocumentDeleteCountTest {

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

    @BeforeAll
    static void initTableInfo() {
        if (TableInfoHelper.getTableInfo(KnowledgeDocumentEntity.class) == null) {
            MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
            assistant.setCurrentNamespace(DocumentDeleteCountTest.class.getName());
            TableInfoHelper.initTableInfo(assistant, KnowledgeDocumentEntity.class);
        }
        if (TableInfoHelper.getTableInfo(KnowledgeBaseEntity.class) == null) {
            MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
            assistant.setCurrentNamespace(DocumentDeleteCountTest.class.getName() + "#kb");
            TableInfoHelper.initTableInfo(assistant, KnowledgeBaseEntity.class);
        }
    }

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    private DocumentServiceImpl service() {
        return new DocumentServiceImpl(documentMapper, chunkMapper, chunkVectorMapper,
                knowledgeBaseMapper, agentKbBindingReadMapper, documentIndexJob, fileFetcher,
                new ChunkConfigResolver(), new ParseConfigResolver());
    }

    private void login(Long userId) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(String.valueOf(userId), null, List.of()));
    }

    private KnowledgeBaseEntity kb(Long id, Long owner, String status) {
        KnowledgeBaseEntity kb = new KnowledgeBaseEntity();
        kb.setId(id);
        kb.setName("kb");
        kb.setStatus(status);
        kb.setCreatedBy(owner);
        return kb;
    }

    private KnowledgeDocumentEntity doc(Long id, Long kbId, String status) {
        KnowledgeDocumentEntity doc = new KnowledgeDocumentEntity();
        doc.setId(id);
        doc.setKbId(kbId);
        doc.setOriginalName("a.pdf");
        doc.setFileType("pdf");
        doc.setFileSize(10L);
        doc.setStatus(status);
        doc.setTotalChunks(0);
        doc.setTotalChars(0L);
        doc.setPageCount(0);
        doc.setParsedChars(0L);
        doc.setCreatedAt(LocalDateTime.now());
        return doc;
    }

    @Test
    @DisplayName("删 READY 文档 → document_count -1")
    void deleteReadyDocDecrementsCount() {
        login(9001L);
        when(documentMapper.selectById(101L)).thenReturn(doc(101L, 5L, "READY"));
        when(knowledgeBaseMapper.selectById(5L)).thenReturn(kb(5L, 9001L, "ACTIVE"));

        service().delete(101L);

        verify(knowledgeBaseMapper).decrementDocumentCount(5L);
    }

    @Test
    @DisplayName("删非 READY（FAILED）文档 → document_count 不变")
    void deleteNonReadyDocDoesNotDecrementCount() {
        login(9001L);
        when(documentMapper.selectById(102L)).thenReturn(doc(102L, 5L, "FAILED"));
        when(knowledgeBaseMapper.selectById(5L)).thenReturn(kb(5L, 9001L, "ACTIVE"));

        service().delete(102L);

        verify(documentMapper).softDeleteById(102L, 9001L);
        verify(chunkMapper).softDeleteByDocument(102L);
        verify(chunkVectorMapper).physicalDeleteByDocument(102L);
        verify(knowledgeBaseMapper, never()).decrementDocumentCount(anyLong());
    }

    @Test
    @DisplayName("删非 READY（UPLOADED）文档 → document_count 不变")
    void deleteUploadedDocDoesNotDecrementCount() {
        login(9001L);
        when(documentMapper.selectById(103L)).thenReturn(doc(103L, 5L, "UPLOADED"));
        when(knowledgeBaseMapper.selectById(5L)).thenReturn(kb(5L, 9001L, "ACTIVE"));

        service().delete(103L);

        verify(knowledgeBaseMapper, never()).decrementDocumentCount(anyLong());
    }

    @Test
    @DisplayName("库已停用（DISABLED）但属于自己 → 文档仍可删（归属与 ACTIVE 是两件事）")
    void deleteDocInDisabledOwnKbStillWorks() {
        login(9001L);
        when(documentMapper.selectById(104L)).thenReturn(doc(104L, 5L, "READY"));
        when(knowledgeBaseMapper.selectById(5L)).thenReturn(kb(5L, 9001L, "DISABLED"));

        service().delete(104L);

        verify(documentMapper).softDeleteById(104L, 9001L);
        verify(knowledgeBaseMapper).decrementDocumentCount(5L);
    }
}
