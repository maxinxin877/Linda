package com.minicoze.server.knowledge.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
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
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;

/**
 * 索引 Job 的两个不变量：
 * 1) 抢不到状态就完全不落库（杜绝并发双跑撞 chunk_ord 唯一约束）；
 * 2) 失败只清理本次运行写入的向量与切片，绝不按文档删光（否则会删掉并发 Job 已写好的向量）。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("文档索引 Job：抢占用例与失败清理")
class DocumentIndexJobTest {

    @Mock
    private KnowledgeDocumentMapper documentMapper;
    @Mock
    private KnowledgeBaseMapper knowledgeBaseMapper;
    @Mock
    private KnowledgeChunkMapper chunkMapper;
    @Mock
    private ChunkVectorMapper chunkVectorMapper;
    @Mock
    private DelegateEmbedder delegateEmbedder;
    @Mock
    private ObjectProvider<EnvEmbedder> envEmbedderProvider;
    @Mock
    private FileFetcher fileFetcher;
    @Mock
    private DocumentTextParser parser;
    @Mock
    private TextChunker chunker;

    private DocumentIndexJob job() {
        return new DocumentIndexJob(documentMapper, knowledgeBaseMapper, chunkMapper, chunkVectorMapper,
                delegateEmbedder, envEmbedderProvider, fileFetcher, parser, chunker);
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

    @Test
    @DisplayName("失败清理顺序：先删向量、再软删 chunk（否则残留孤儿向量）")
    void failureCleanupDeletesVectorsBeforeChunks() {
        when(documentMapper.selectById(7L)).thenReturn(doc("UPLOADED"));
        when(knowledgeBaseMapper.selectById(3L)).thenReturn(kb());
        when(documentMapper.update(isNull(), any())).thenReturn(1);
        when(fileFetcher.fetch(any())).thenReturn("hello".getBytes());
        when(parser.parse(any(), eq("txt"))).thenReturn(new DocumentTextParser.ParsedText("hello world", 1));
        when(chunker.chunk(any())).thenReturn(List.of("chunk-a", "chunk-b"));
        doAnswer(inv -> {
            KnowledgeChunkEntity row = inv.getArgument(0, KnowledgeChunkEntity.class);
            row.setId(100L + row.getChunkOrd());
            return 1;
        }).when(chunkMapper).insert(any(KnowledgeChunkEntity.class));
        when(delegateEmbedder.embed(anyLong(), anyInt(), any()))
                .thenThrow(new BusinessException(ErrorCode.UPSTREAM_ERROR, "boom"));

        job().run(7L);

        InOrder inOrder = inOrder(chunkVectorMapper, chunkMapper);
        inOrder.verify(chunkVectorMapper).physicalDeleteByChunkIds(List.of(100L, 101L));
        inOrder.verify(chunkMapper).softDeleteByChunkIds(List.of(100L, 101L));
    }

    @Test
    @DisplayName("切片插入中途失败 → 只清理已成功插入的那几条 chunk")
    void insertChunksPartiallyFailsCleansOnlyInserted() {
        when(documentMapper.selectById(7L)).thenReturn(doc("UPLOADED"));
        when(knowledgeBaseMapper.selectById(3L)).thenReturn(kb());
        when(documentMapper.update(isNull(), any())).thenReturn(1);
        when(fileFetcher.fetch(any())).thenReturn("hello".getBytes());
        when(parser.parse(any(), eq("txt"))).thenReturn(new DocumentTextParser.ParsedText("hello world", 1));
        when(chunker.chunk(any())).thenReturn(List.of("chunk-a", "chunk-b", "chunk-c"));
        // 第 1 条插入成功（回填 id=100），第 2 条插入抛异常 → 只落库了 chunk-a
        doAnswer(inv -> {
            KnowledgeChunkEntity row = inv.getArgument(0, KnowledgeChunkEntity.class);
            if (row.getChunkOrd() == 1) {
                throw new RuntimeException("db boom");
            }
            row.setId(100L + row.getChunkOrd());
            return 1;
        }).when(chunkMapper).insert(any(KnowledgeChunkEntity.class));

        job().run(7L);

        verify(chunkVectorMapper).physicalDeleteByChunkIds(List.of(100L));
        verify(chunkMapper).softDeleteByChunkIds(List.of(100L));
        // 未成功插入的 chunk 不该出现在清理名单里
        verify(chunkVectorMapper, never()).physicalDeleteByChunkIds(List.of(100L, 101L, 102L));
        verify(chunkMapper, never()).softDeleteByChunkIds(List.of(100L, 101L, 102L));
    }

    @Test
    @DisplayName("失败落库：状态置 FAILED、切片计数归零（不能卡在 PARSING）")
    void failureMarksFailedAndZeroesCounts() {
        when(documentMapper.selectById(7L)).thenReturn(doc("UPLOADED"));
        when(knowledgeBaseMapper.selectById(3L)).thenReturn(kb());
        when(documentMapper.update(isNull(), any())).thenReturn(1);
        when(fileFetcher.fetch(any())).thenReturn("hello".getBytes());
        when(parser.parse(any(), eq("txt"))).thenReturn(new DocumentTextParser.ParsedText("hello world", 1));
        when(chunker.chunk(any())).thenReturn(List.of("chunk-a", "chunk-b"));
        doAnswer(inv -> {
            KnowledgeChunkEntity row = inv.getArgument(0, KnowledgeChunkEntity.class);
            row.setId(100L + row.getChunkOrd());
            return 1;
        }).when(chunkMapper).insert(any(KnowledgeChunkEntity.class));
        when(delegateEmbedder.embed(anyLong(), anyInt(), any()))
                .thenThrow(new BusinessException(ErrorCode.UPSTREAM_ERROR, "boom"));

        job().run(7L);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<UpdateWrapper<KnowledgeDocumentEntity>> captor =
                ArgumentCaptor.forClass(UpdateWrapper.class);
        verify(documentMapper, atLeastOnce()).update(isNull(), captor.capture());
        List<UpdateWrapper<KnowledgeDocumentEntity>> wrappers = captor.getAllValues();

        // 状态必须被推进到 FAILED，且不能误置 READY
        assertThat(wrappers).anyMatch(w -> valuesOf(w).contains("FAILED"));
        assertThat(wrappers).noneMatch(w -> valuesOf(w).contains("READY"));

        // 切片计数必须归零，避免 index-status 显示 totalChunks=N 而实际有效切片为 0
        UpdateWrapper<KnowledgeDocumentEntity> failed = wrappers.stream()
                .filter(w -> valuesOf(w).contains("FAILED"))
                .findFirst()
                .orElseThrow();
        assertThat(failed.getSqlSet()).contains("total_chunks").contains("total_chars");
        assertThat(valuesOf(failed)).contains(0);
    }

    private List<Object> valuesOf(UpdateWrapper<KnowledgeDocumentEntity> wrapper) {
        return List.copyOf(wrapper.getParamNameValuePairs().values());
    }
}
