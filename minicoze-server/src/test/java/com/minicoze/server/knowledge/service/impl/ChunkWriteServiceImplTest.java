package com.minicoze.server.knowledge.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.knowledge.chunk.EmbedContentBuilder;
import com.minicoze.server.knowledge.dto.CreateChunkDTO;
import com.minicoze.server.knowledge.dto.UpdateChunkDTO;
import com.minicoze.server.knowledge.entity.KnowledgeBaseEntity;
import com.minicoze.server.knowledge.entity.KnowledgeChunkEntity;
import com.minicoze.server.knowledge.entity.KnowledgeDocumentEntity;
import com.minicoze.server.knowledge.mapper.ChunkVectorMapper;
import com.minicoze.server.knowledge.mapper.KnowledgeBaseMapper;
import com.minicoze.server.knowledge.mapper.KnowledgeChunkMapper;
import com.minicoze.server.knowledge.mapper.KnowledgeDocumentMapper;
import com.minicoze.server.knowledge.service.Embedder;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;

/**
 * 切片写接口的不变量：
 * 1) 写切片行与写向量行必须在同一事务里（向量缺失 → 检索静默不命中）；
 * 2) 编辑内容后必须重算向量，且维度等于知识库冻结维度；
 * 3) 删除切片必须连带物理删向量（否则成孤儿向量）；
 * 4) 维度不匹配时必须拒绝，不能写入「永远召不回来」的向量；
 * 5) 切片写接口必须做归属校验（切片无 created_by，归属挂在文档 → 知识库上）。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ChunkWriteServiceImplTest {

    private static final Long KB_ID = 3L;
    private static final Long DOC_ID = 7L;
    private static final Long CHUNK_ID = 11L;
    private static final int DIM = 1024;
    private static final Long MODEL_ID = 1900000000000000001L;

    @Mock
    private KnowledgeChunkMapper chunkMapper;
    @Mock
    private ChunkVectorMapper chunkVectorMapper;
    @Mock
    private KnowledgeDocumentMapper documentMapper;
    @Mock
    private KnowledgeBaseMapper knowledgeBaseMapper;
    @Mock
    private EmbedderResolver embedderResolver;
    @Mock
    private Embedder embedder;
    @Mock
    private PlatformTransactionManager txManager;

    private ChunkWriteServiceImpl service;

    @BeforeEach
    void setUp() {
        // 当前登录用户：切片写接口按 created_by 做归属过滤，没身份会直接 401
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("1", null, List.of()));
        // 事务模板需要真实的 TransactionStatus；这里给一个「立刻提交」的假实现
        when(txManager.getTransaction(any(TransactionDefinition.class)))
                .thenAnswer(inv -> new SimpleTransactionStatus());
        doNothing().when(txManager).commit(any(TransactionStatus.class));
        doNothing().when(txManager).rollback(any(TransactionStatus.class));

        service = new ChunkWriteServiceImpl(chunkMapper, chunkVectorMapper, documentMapper,
                knowledgeBaseMapper, embedderResolver, txManager, new EmbedContentBuilder());
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private KnowledgeBaseEntity kb() {
        KnowledgeBaseEntity kb = new KnowledgeBaseEntity();
        kb.setId(KB_ID);
        kb.setStatus("ACTIVE");
        kb.setEmbeddingModelId(MODEL_ID);
        kb.setEmbeddingDim(DIM);
        kb.setCreatedBy(1L);
        return kb;
    }

    private KnowledgeDocumentEntity doc(String status) {
        KnowledgeDocumentEntity doc = new KnowledgeDocumentEntity();
        doc.setId(DOC_ID);
        doc.setKbId(KB_ID);
        doc.setStatus(status);
        return doc;
    }

    private KnowledgeChunkEntity chunk() {
        KnowledgeChunkEntity chunk = new KnowledgeChunkEntity();
        chunk.setId(CHUNK_ID);
        chunk.setKbId(KB_ID);
        chunk.setDocumentId(DOC_ID);
        chunk.setChunkOrd(2);
        chunk.setContent("旧内容");
        chunk.setCharCount(3);
        chunk.setEnabled(true);
        return chunk;
    }

    private void stubReadyDoc() {
        when(documentMapper.selectById(DOC_ID)).thenReturn(doc("READY"));
        when(knowledgeBaseMapper.selectById(KB_ID)).thenReturn(kb());
        when(embedderResolver.resolve(any())).thenReturn(embedder);
        when(chunkMapper.maxChunkOrd(DOC_ID)).thenReturn(2);
        when(chunkMapper.countActiveByDocument(DOC_ID)).thenReturn(3L);
        when(chunkMapper.sumActiveCharsByDocument(DOC_ID)).thenReturn(30L);
    }

    private float[] vector() {
        float[] v = new float[DIM];
        v[0] = 0.5f;
        return v;
    }

    @Test
    @DisplayName("新增切片：切片行与向量行写在同一事务里，维度等于知识库冻结维度")
    void createWritesChunkAndVectorTogether() {
        stubReadyDoc();
        when(embedder.embed(eq(MODEL_ID), eq(DIM), any())).thenReturn(List.of(vector()));
        when(chunkMapper.insert(any(KnowledgeChunkEntity.class))).thenAnswer(inv -> {
            KnowledgeChunkEntity row = inv.getArgument(0);
            row.setId(CHUNK_ID);
            return 1;
        });
        when(chunkMapper.selectById(CHUNK_ID)).thenReturn(chunk());

        var vo = service.create(DOC_ID, new CreateChunkDTO("新内容", true));

        assertThat(vo.content()).isEqualTo("新内容");
        // 切片行 + 向量行 + 文档统计回写：都发生了
        verify(chunkMapper).insert(any(KnowledgeChunkEntity.class));
        verify(chunkVectorMapper).insertIgnore(eq(CHUNK_ID), eq(DIM), anyString());
        verify(documentMapper).update(any(), any());
    }

    @Test
    @DisplayName("编辑切片内容：必须重算并覆盖向量（不能只改文本）")
    void updateRecomputesVector() {
        stubReadyDoc();
        when(chunkMapper.selectById(CHUNK_ID)).thenReturn(chunk());
        when(embedder.embed(eq(MODEL_ID), eq(DIM), any())).thenReturn(List.of(vector()));

        var vo = service.update(CHUNK_ID, new UpdateChunkDTO("改过的内容"));

        assertThat(vo.content()).isEqualTo("改过的内容");
        // upsert：ON CONFLICT DO UPDATE，确保旧向量被覆盖
        verify(chunkVectorMapper).upsert(eq(CHUNK_ID), eq(DIM), anyString());
        verify(chunkVectorMapper, never()).insertIgnore(anyLong(), anyInt(), anyString());
    }

    @Test
    @DisplayName("手工改切片内容后，向量输入文本同步刷新（不能留旧值）")
    void manualEditRefreshesEmbedContent() {
        // 文档快照开启了表格双版本
        KnowledgeDocumentEntity doc = doc("READY");
        doc.setParseConfig(Map.of("tableDualVersion", true));
        doc.setOriginalName("报价.pdf");
        when(documentMapper.selectById(DOC_ID)).thenReturn(doc);
        when(knowledgeBaseMapper.selectById(KB_ID)).thenReturn(kb());
        when(embedderResolver.resolve(any())).thenReturn(embedder);
        when(chunkMapper.selectById(CHUNK_ID)).thenReturn(chunk());
        when(embedder.embed(eq(MODEL_ID), eq(DIM), any())).thenReturn(List.of(vector()));

        service.update(CHUNK_ID, new UpdateChunkDTO("| 型号 | 价格 |\n|---|---|\n| A1 | 999 |"));

        // 期望：向量输入里的价格跟着变成 999（反例：仍是 100 → 检索命中的是旧语义）
        ArgumentCaptor<List<String>> captor = ArgumentCaptor.forClass(List.class);
        verify(embedder).embed(eq(MODEL_ID), eq(DIM), captor.capture());
        assertThat(captor.getValue().get(0)).contains("型号：A1").contains("价格：999");
    }

    @Test
    @DisplayName("文档没开解析配置时，向量输入就是正文（embed_content 落 NULL）")
    void noParseConfigEmbedsContentDirectly() {
        stubReadyDoc();
        when(chunkMapper.selectById(CHUNK_ID)).thenReturn(chunk());
        when(embedder.embed(eq(MODEL_ID), eq(DIM), any())).thenReturn(List.of(vector()));

        var vo = service.update(CHUNK_ID, new UpdateChunkDTO("普通正文"));

        assertThat(vo.embedContent()).isNull();
        ArgumentCaptor<List<String>> captor = ArgumentCaptor.forClass(List.class);
        verify(embedder).embed(eq(MODEL_ID), eq(DIM), captor.capture());
        assertThat(captor.getValue().get(0)).isEqualTo("普通正文");
    }

    @Test
    @DisplayName("删除切片：软删切片 + 物理删向量")
    void deleteRemovesVector() {
        stubReadyDoc();
        when(chunkMapper.selectById(CHUNK_ID)).thenReturn(chunk());

        service.delete(CHUNK_ID);

        verify(chunkMapper).softDeleteById(CHUNK_ID);
        verify(chunkVectorMapper).physicalDeleteByChunkId(CHUNK_ID);
    }

    @Test
    @DisplayName("向量维度与知识库冻结维度不一致时必须拒绝写入")
    void rejectsDimensionMismatch() {
        stubReadyDoc();
        float[] wrong = new float[768];
        when(embedder.embed(eq(MODEL_ID), eq(DIM), any())).thenReturn(List.of(wrong));

        assertThatThrownBy(() -> service.create(DOC_ID, new CreateChunkDTO("新内容", true)))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getCode())
                .isEqualTo(ErrorCode.VECTOR_DIM_MISMATCH.getCode());

        // 维度不对就不能落库：切片行与向量行都不该写
        verify(chunkMapper, never()).insert(any(KnowledgeChunkEntity.class));
        verify(chunkVectorMapper, never()).insertIgnore(anyLong(), anyInt(), anyString());
    }

    @Test
    @DisplayName("文档不存在时返回 40400，且不泄露更多细节")
    void rejectsMissingDocument() {
        when(documentMapper.selectById(DOC_ID)).thenReturn(null);

        assertThatThrownBy(() -> service.create(DOC_ID, new CreateChunkDTO("新内容", true)))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getCode())
                .isEqualTo(ErrorCode.NOT_FOUND.getCode());
    }

    @Test
    @DisplayName("切片不存在时返回 40400")
    void rejectsMissingChunk() {
        when(chunkMapper.selectById(CHUNK_ID)).thenReturn(null);

        assertThatThrownBy(() -> service.update(CHUNK_ID, new UpdateChunkDTO("x")))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getCode())
                .isEqualTo(ErrorCode.NOT_FOUND.getCode());
    }

    @Test
    @DisplayName("文档未索引完成（READY）时不允许手工改切片")
    void rejectsNonReadyDocument() {
        when(documentMapper.selectById(DOC_ID)).thenReturn(doc("PARSING"));
        when(knowledgeBaseMapper.selectById(KB_ID)).thenReturn(kb());

        assertThatThrownBy(() -> service.create(DOC_ID, new CreateChunkDTO("新内容", true)))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getCode())
                .isEqualTo(ErrorCode.DOCUMENT_STATUS_ILLEGAL.getCode());
    }

    @Test
    @DisplayName("删除他人库的切片必须拒绝，且不删切片、不动向量")
    void deleteRejectsOtherUsersChunk() {
        stubReadyDoc();
        KnowledgeBaseEntity otherKb = kb();
        otherKb.setCreatedBy(2L);
        when(knowledgeBaseMapper.selectById(KB_ID)).thenReturn(otherKb);
        when(chunkMapper.selectById(CHUNK_ID)).thenReturn(chunk());

        assertThatThrownBy(() -> service.delete(CHUNK_ID))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getCode())
                .isEqualTo(ErrorCode.NOT_FOUND.getCode());

        verify(chunkMapper, never()).softDeleteById(anyLong());
        verify(chunkVectorMapper, never()).physicalDeleteByChunkId(anyLong());
    }

    @Test
    @DisplayName("启用/禁用他人库的切片必须拒绝，且不写 enabled")
    void setEnabledRejectsOtherUsersChunk() {
        stubReadyDoc();
        KnowledgeBaseEntity otherKb = kb();
        otherKb.setCreatedBy(2L);
        when(knowledgeBaseMapper.selectById(KB_ID)).thenReturn(otherKb);
        when(chunkMapper.selectById(CHUNK_ID)).thenReturn(chunk());

        assertThatThrownBy(() -> service.setEnabled(CHUNK_ID, false))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getCode())
                .isEqualTo(ErrorCode.NOT_FOUND.getCode());

        verify(chunkMapper, never()).update(any(), any());
    }

    @Test
    @DisplayName("禁用切片：不改内容也不动向量，只翻 enabled")
    void setEnabledKeepsVector() {
        stubReadyDoc();
        when(chunkMapper.selectById(CHUNK_ID)).thenReturn(chunk());

        var vo = service.setEnabled(CHUNK_ID, false);

        assertThat(vo.enabled()).isFalse();
        verify(chunkVectorMapper, never()).upsert(anyLong(), anyInt(), anyString());
        verify(chunkVectorMapper, never()).physicalDeleteByChunkId(anyLong());
    }
}
