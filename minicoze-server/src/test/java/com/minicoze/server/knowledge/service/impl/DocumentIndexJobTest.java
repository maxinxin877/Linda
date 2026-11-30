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
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.knowledge.chunk.ChunkResult;
import com.minicoze.server.knowledge.chunk.DocumentChunker;
import com.minicoze.server.knowledge.chunk.EmbedContentBuilder;
import com.minicoze.server.knowledge.parser.BlockType;
import com.minicoze.server.knowledge.parser.DocBlock;
import com.minicoze.server.knowledge.parser.DocumentCleaner;
import com.minicoze.server.knowledge.parser.ParsedDocument;
import com.minicoze.server.knowledge.parser.ParserRegistry;
import com.minicoze.server.knowledge.entity.KnowledgeBaseEntity;
import com.minicoze.server.knowledge.entity.KnowledgeChunkEntity;
import com.minicoze.server.knowledge.entity.KnowledgeDocumentEntity;
import com.minicoze.server.knowledge.mapper.ChunkVectorMapper;
import com.minicoze.server.knowledge.mapper.KnowledgeBaseMapper;
import com.minicoze.server.knowledge.mapper.KnowledgeChunkMapper;
import com.minicoze.server.knowledge.mapper.KnowledgeDocumentMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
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
    private EmbedderResolver embedderResolver;
    @Mock
    private DirectEmbedder directEmbedder;
    @Mock
    private FileFetcher fileFetcher;
    @Mock
    private ParserRegistry parserRegistry;
    @Mock
    private DocumentChunker chunker;

    private DocumentIndexJob job() {
        // Embedder 的选择已抽到 EmbedderResolver，这里把 resolver 指回 mock 的 embedder。
        // lenient：部分用例（如抢锁失败）根本不会走到向量化，严格模式会报 UnnecessaryStubbing。
        lenient().when(embedderResolver.resolve(any())).thenReturn(directEmbedder);
        return new DocumentIndexJob(documentMapper, knowledgeBaseMapper, chunkMapper, chunkVectorMapper,
                embedderResolver, fileFetcher, parserRegistry, chunker, new DocumentCleaner(),
                new EmbedContentBuilder());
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

    /** 构造解析结果：一个段落块，1 页 */
    private ParsedDocument parsed(String text) {
        return new ParsedDocument("txt", 1,
                List.of(DocBlock.paragraph(text, 1)));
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
        verify(chunkVectorMapper, never()).insertIgnore(anyLong(), anyInt(), any());
    }

    @Test
    @DisplayName("索引失败 → 只删本次写入的 chunk 向量，绝不按文档删光")
    void failureDeletesOnlyOwnVectors() {
        when(documentMapper.selectById(7L)).thenReturn(doc("UPLOADED"));
        when(knowledgeBaseMapper.selectById(3L)).thenReturn(kb());
        when(documentMapper.update(isNull(), any())).thenReturn(1); // 抢到
        when(fileFetcher.fetch(any())).thenReturn("hello".getBytes());
        when(parserRegistry.parse(any(), eq("txt"), any())).thenReturn(parsed("hello world"));
        when(chunker.chunk(any(), any())).thenReturn(List.of(new ChunkResult("chunk-a", null, null), new ChunkResult("chunk-b", null, null)));
        // chunkMapper.insert 要给自增 id：用 doAnswer 回填
        doAnswer(inv -> {
            KnowledgeChunkEntity row = inv.getArgument(0, KnowledgeChunkEntity.class);
            row.setId(100L + row.getChunkOrd());
            return 1;
        }).when(chunkMapper).insert(any(KnowledgeChunkEntity.class));
        when(directEmbedder.embed(anyLong(), anyInt(), any()))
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
        when(parserRegistry.parse(any(), eq("txt"), any())).thenReturn(parsed("hello world"));
        when(chunker.chunk(any(), any())).thenReturn(List.of(new ChunkResult("chunk-a", null, null), new ChunkResult("chunk-b", null, null)));
        doAnswer(inv -> {
            KnowledgeChunkEntity row = inv.getArgument(0, KnowledgeChunkEntity.class);
            row.setId(100L + row.getChunkOrd());
            return 1;
        }).when(chunkMapper).insert(any(KnowledgeChunkEntity.class));
        when(directEmbedder.embed(anyLong(), anyInt(), any()))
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
        when(parserRegistry.parse(any(), eq("txt"), any())).thenReturn(parsed("hello world"));
        when(chunker.chunk(any(), any())).thenReturn(List.of(
                new ChunkResult("chunk-a", null, null),
                new ChunkResult("chunk-b", null, null),
                new ChunkResult("chunk-c", null, null)));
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
        when(parserRegistry.parse(any(), eq("txt"), any())).thenReturn(parsed("hello world"));
        when(chunker.chunk(any(), any())).thenReturn(List.of(new ChunkResult("chunk-a", null, null), new ChunkResult("chunk-b", null, null)));
        doAnswer(inv -> {
            KnowledgeChunkEntity row = inv.getArgument(0, KnowledgeChunkEntity.class);
            row.setId(100L + row.getChunkOrd());
            return 1;
        }).when(chunkMapper).insert(any(KnowledgeChunkEntity.class));
        when(directEmbedder.embed(anyLong(), anyInt(), any()))
                .thenThrow(new BusinessException(ErrorCode.UPSTREAM_ERROR, "boom"));

        job().run(7L);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<UpdateWrapper<KnowledgeDocumentEntity>> captor =
                ArgumentCaptor.forClass(UpdateWrapper.class);
        verify(documentMapper, atLeastOnce()).update(isNull(), captor.capture());
        List<UpdateWrapper<KnowledgeDocumentEntity>> wrappers = captor.getAllValues();

        // 状态必须被推进到 FAILED，且不能误置 READY
        // 注意只看 set 子句：where 里的 ne(status,READY) 不算「置 READY」
        UpdateWrapper<KnowledgeDocumentEntity> failed = wrappers.stream()
                .filter(w -> setClause(w).contains("status=FAILED"))
                .findFirst()
                .orElseThrow();
        assertThat(wrappers).noneMatch(w -> setClause(w).contains("status=READY"));

        // 切片计数必须归零，避免 index-status 显示 totalChunks=N 而实际有效切片为 0
        assertThat(setClause(failed)).contains("total_chunks=0").contains("total_chars=0");
        // 失败原因与失败阶段必须落库
        assertThat(valuesOf(failed)).contains("boom", "EMBEDDING");
    }

    @Test
    @DisplayName("清理抛异常 → 仍然落 FAILED（清理不能阻断 markFailed）")
    void cleanupFailureStillMarksFailed() {
        when(documentMapper.selectById(7L)).thenReturn(doc("UPLOADED"));
        when(knowledgeBaseMapper.selectById(3L)).thenReturn(kb());
        when(documentMapper.update(isNull(), any())).thenReturn(1);
        when(fileFetcher.fetch(any())).thenReturn("hello".getBytes());
        when(parserRegistry.parse(any(), eq("txt"), any())).thenReturn(parsed("hello world"));
        when(chunker.chunk(any(), any())).thenReturn(List.of(new ChunkResult("chunk-a", null, null), new ChunkResult("chunk-b", null, null)));
        doAnswer(inv -> {
            KnowledgeChunkEntity row = inv.getArgument(0, KnowledgeChunkEntity.class);
            row.setId(100L + row.getChunkOrd());
            return 1;
        }).when(chunkMapper).insert(any(KnowledgeChunkEntity.class));
        when(directEmbedder.embed(anyLong(), anyInt(), any()))
                .thenThrow(new BusinessException(ErrorCode.UPSTREAM_ERROR, "boom"));
        // 清理向量时炸掉：不能因此跳过 markFailed
        when(chunkVectorMapper.physicalDeleteByChunkIds(any())).thenThrow(new RuntimeException("cleanup boom"));

        job().run(7L);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<UpdateWrapper<KnowledgeDocumentEntity>> captor =
                ArgumentCaptor.forClass(UpdateWrapper.class);
        verify(documentMapper, atLeastOnce()).update(isNull(), captor.capture());
        // 文档状态仍被置为 FAILED
        assertThat(captor.getAllValues()).anyMatch(w -> setClause(w).contains("status=FAILED"));
        // 向量清理失败不应阻断 chunk 软删（两步各自兜底）
        verify(chunkMapper).softDeleteByChunkIds(List.of(100L, 101L));
    }

    @Test
    @DisplayName("抢占 SQL 必须带 status IN (UPLOADED,FAILED) 与 deleted_at IS NULL")
    void claimSqlGuardsStatusAndDeletedAt() {
        when(documentMapper.selectById(7L)).thenReturn(doc("UPLOADED"));
        when(documentMapper.update(isNull(), any())).thenReturn(1);
        // 知识库查不到 → 抢占后直接进入失败分支，减少无关调用
        when(knowledgeBaseMapper.selectById(3L)).thenReturn(null);

        job().run(7L);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<UpdateWrapper<KnowledgeDocumentEntity>> captor =
                ArgumentCaptor.forClass(UpdateWrapper.class);
        verify(documentMapper, atLeastOnce()).update(isNull(), captor.capture());
        // 抢占那一轮的 update：set 子句里状态被置为 PARSING
        UpdateWrapper<KnowledgeDocumentEntity> claim = captor.getAllValues().stream()
                .filter(w -> setClause(w).contains("status=PARSING"))
                .findFirst()
                .orElseThrow();

        // where 条件的参数要渲染后才进参数 map，这里先渲染再断言字面值
        String where = whereClause(claim);
        assertThat(where).contains("status IN (UPLOADED,FAILED)");
        assertThat(where).contains("deleted_at IS NULL");
    }

    @Test
    @DisplayName("清洗接入流水线：页码行在切分前就被去掉（切分器收到的块少了一个）")
    void cleaningRunsBeforeChunking() {
        when(documentMapper.selectById(7L)).thenReturn(docWithParseConfig("UPLOADED",
                Map.of("removePageNumbers", true)));
        when(knowledgeBaseMapper.selectById(3L)).thenReturn(kb());
        when(documentMapper.update(isNull(), any())).thenReturn(1);
        when(fileFetcher.fetch(any())).thenReturn("hello".getBytes());
        when(parserRegistry.parse(any(), eq("txt"), any())).thenReturn(new ParsedDocument("txt", 1,
                List.of(DocBlock.paragraph("正文", 1), DocBlock.paragraph("12", 1))));
        when(chunker.chunk(any(), any())).thenReturn(List.of(new ChunkResult("chunk-a", null, null)));
        doAnswer(inv -> {
            KnowledgeChunkEntity row = inv.getArgument(0, KnowledgeChunkEntity.class);
            row.setId(100L);
            return 1;
        }).when(chunkMapper).insert(any(KnowledgeChunkEntity.class));
        when(directEmbedder.embed(anyLong(), anyInt(), any()))
                .thenReturn(List.of(new float[1024]));

        job().run(7L);

        ArgumentCaptor<ParsedDocument> captor = ArgumentCaptor.forClass(ParsedDocument.class);
        verify(chunker).chunk(captor.capture(), any());
        assertThat(captor.getValue().blocks()).extracting(DocBlock::text)
                .containsExactly("正文");
    }

    @Test
    @DisplayName("对照：文档没配 parse_config 时一行都不删（存量库行为不变）")
    void noParseConfigKeepsAllBlocks() {
        when(documentMapper.selectById(7L)).thenReturn(doc("UPLOADED"));
        when(knowledgeBaseMapper.selectById(3L)).thenReturn(kb());
        when(documentMapper.update(isNull(), any())).thenReturn(1);
        when(fileFetcher.fetch(any())).thenReturn("hello".getBytes());
        when(parserRegistry.parse(any(), eq("txt"), any())).thenReturn(new ParsedDocument("txt", 1,
                List.of(DocBlock.paragraph("正文", 1), DocBlock.paragraph("12", 1))));
        when(chunker.chunk(any(), any())).thenReturn(List.of(new ChunkResult("chunk-a", null, null)));
        doAnswer(inv -> {
            KnowledgeChunkEntity row = inv.getArgument(0, KnowledgeChunkEntity.class);
            row.setId(100L);
            return 1;
        }).when(chunkMapper).insert(any(KnowledgeChunkEntity.class));
        when(directEmbedder.embed(anyLong(), anyInt(), any()))
                .thenReturn(List.of(new float[1024]));

        job().run(7L);

        ArgumentCaptor<ParsedDocument> captor = ArgumentCaptor.forClass(ParsedDocument.class);
        verify(chunker).chunk(captor.capture(), any());
        assertThat(captor.getValue().blocks()).extracting(DocBlock::text)
                .containsExactly("正文", "12");
    }

    private KnowledgeDocumentEntity docWithParseConfig(String status, Map<String, Object> parseConfig) {
        KnowledgeDocumentEntity doc = doc(status);
        doc.setParseConfig(parseConfig);
        return doc;
    }

    /** set 的值在 set() 时即进参数 map，where 的值要等 getSqlSegment() 渲染后才进 map */
    private static final Pattern PARAM_PLACEHOLDER = Pattern.compile("#\\{ew\\.paramNameValuePairs\\.(\\w+)}");

    /** 把 SQL 片段里的参数占位符还原成字面值 */
    private String literal(String fragment, Map<String, Object> params) {
        if (fragment == null) {
            return "";
        }
        Matcher matcher = PARAM_PLACEHOLDER.matcher(fragment);
        StringBuilder sb = new StringBuilder();
        while (matcher.find()) {
            Object value = params.get(matcher.group(1));
            matcher.appendReplacement(sb, Matcher.quoteReplacement(value == null ? "null" : String.valueOf(value)));
        }
        matcher.appendTail(sb);
        return sb.toString();
    }

    /** set 子句的字面值，如 "status=FAILED,total_chunks=0,total_chars=0" */
    private String setClause(UpdateWrapper<KnowledgeDocumentEntity> wrapper) {
        return literal(wrapper.getSqlSet(), wrapper.getParamNameValuePairs());
    }

    /** where 子句的字面值（会先触发渲染，参数此时才进 map） */
    private String whereClause(UpdateWrapper<KnowledgeDocumentEntity> wrapper) {
        return literal(wrapper.getSqlSegment(), wrapper.getParamNameValuePairs());
    }

    private List<Object> valuesOf(UpdateWrapper<KnowledgeDocumentEntity> wrapper) {
        // 不能用 List.copyOf：set("failed_reason", null) 会往 map 里塞 null 元素，List.copyOf 直接 NPE
        return new ArrayList<>(wrapper.getParamNameValuePairs().values());
    }
}
