package com.minicoze.server.knowledge.service.impl;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.model.BusinessException;
import com.minicoze.server.knowledge.entity.KnowledgeBaseEntity;
import com.minicoze.server.knowledge.entity.KnowledgeChunkEntity;
import com.minicoze.server.knowledge.entity.KnowledgeDocumentEntity;
import com.minicoze.server.knowledge.mapper.ChunkVectorMapper;
import com.minicoze.server.knowledge.mapper.KnowledgeBaseMapper;
import com.minicoze.server.knowledge.mapper.KnowledgeChunkMapper;
import com.minicoze.server.knowledge.mapper.KnowledgeDocumentMapper;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

/**
 * 索引 Job 的两个不变量：
 * 1) 抢不到状态就完全不落库（杜绝并发双跑撞 chunk_ord 唯一约束）；
 * 2) 失败只清理本次运行写入的向量与切片，绝不按文档删光（否则会删掉并发 Job 已写好的向量）。
 */
@DisplayName("文档索引 Job：抢占用例与失败清理")
class DocumentIndexJobTest {

    private final KnowledgeDocumentMapper documentMapper = mock(KnowledgeDocumentMapper.class);
    private final KnowledgeBaseMapper knowledgeBaseMapper = mock(KnowledgeBaseMapper.class);
    private final KnowledgeChunkMapper chunkMapper = mock(KnowledgeChunkMapper.class);
    private final ChunkVectorMapper chunkVectorMapper = mock(ChunkVectorMapper.class);
    private final DelegateEmbedder delegateEmbedder = mock(DelegateEmbedder.class);
    private final FileFetcher fileFetcher = mock(FileFetcher.class);
    private final DocumentTextParser parser = mock(DocumentTextParser.class);
    private final TextChunker chunker = mock(TextChunker.class);

    private DocumentIndexJob job() {
        @SuppressWarnings("unchecked")
        ObjectProvider<EnvEmbedder> provider = mock(ObjectProvider.class);
        return new DocumentIndexJob(documentMapper, knowledgeBaseMapper, chunkMapper, chunkVectorMapper,
                delegateEmbedder, provider, fileFetcher, parser, chunker);
    }

    private KnowledgeDocumentEntity doc(String status) {
        KnowledgeDocumentEntity doc = new KnowledgeDocumentEntity();
        doc.setId(7L);
        doc.setKbId(3L);
        doc.setStatus(status);
        doc.setFileUrl("http://x/a.txt");
        doc.setFileType("txt");
        return doc;
    }

    private KnowledgeBaseEntity kb() {
        KnowledgeBaseEntity kb = new KnowledgeBaseEntity();
        kb.setId(3L);
        kb.setEmbeddingModelId(1001L);
        kb.setEmbeddingDim(1024);
        return kb;
    }

    @Test
    @DisplayName("抢占失败（已有任务在跑）→ 不写任何 chunk、不写向量")
    void claimLostDoesNotWrite() {
        when(documentMapper.selectById(7L)).thenReturn(doc("PARSING"));
        when(knowledgeBaseMapper.selectById(3L)).thenReturn(kb());
        when(documentMapper.update(isNull(), any())).thenReturn(0); // 抢不到

        job().run(7L);

        verify(chunkMapper, never()).insert(any(KnowledgeChunkEntity.class));
        verify(chunkVectorMapper, never()).insertIgnore(anyLong(), any());
    }

    @Test
    @DisplayName("索引失败 → 只删本次写入的 chunk 向量，绝不按文档删光")
    void failureDeletesOnlyOwnVectors() {
        when(documentMapper.selectById(7L)).thenReturn(doc("UPLOADED"));
        when(knowledgeBaseMapper.selectById(3L)).thenReturn(kb());
        when(documentMapper.update(isNull(), any())).thenReturn(1); // 抢到
        when(fileFetcher.fetch(any())).thenReturn("hello".getBytes());
        when(parser.parse(any(), eq("txt"))).thenReturn(new DocumentTextParser.ParsedText("hello world", 1));
        when(chunker.chunk(any())).thenReturn(List.of("chunk-a", "chunk-b"));
        // chunkMapper.insert 要给自增 id：用 doAnswer 回填
        doAnswer(inv -> {
            KnowledgeChunkEntity row = inv.getArgument(0, KnowledgeChunkEntity.class);
            row.setId(100L + row.getChunkOrd());
            return 1;
        }).when(chunkMapper).insert(any(KnowledgeChunkEntity.class));
        when(delegateEmbedder.embed(anyLong(), anyInt(), any()))
                .thenThrow(new BusinessException(ErrorCode.UPSTREAM_ERROR, "boom"));

        job().run(7L);

        verify(chunkVectorMapper, never()).physicalDeleteByDocument(anyLong());
        verify(chunkVectorMapper).physicalDeleteByChunkIds(List.of(100L, 101L));
        verify(chunkMapper).softDeleteByChunkIds(List.of(100L, 101L));
    }
}
