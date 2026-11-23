package com.minicoze.server.knowledge.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.minicoze.server.knowledge.dto.RetrieveDTO;
import com.minicoze.server.knowledge.dto.RetrieveTestDTO;
import com.minicoze.server.knowledge.entity.KnowledgeBaseEntity;
import com.minicoze.server.knowledge.mapper.AgentKbBindingReadMapper;
import com.minicoze.server.knowledge.mapper.ChunkLexicalMapper;
import com.minicoze.server.knowledge.mapper.ChunkVectorMapper;
import com.minicoze.server.knowledge.mapper.KnowledgeBaseMapper;
import com.minicoze.server.knowledge.mapper.RetrieveTraceMapper;
import com.minicoze.server.knowledge.service.KnowledgeBaseService;
import com.minicoze.server.knowledge.vo.HitVO;
import com.minicoze.server.knowledge.vo.RetrieveResultVO;
import com.minicoze.server.security.JwtAuthenticationFilter;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * 混合检索（词法 + 向量）的行为。
 *
 * 最要紧的一条是「α=0 与现网等价」：词法路一旦在 α=0 时仍然执行，
 * 就会多一次全表 ILIKE 扫描（每库 200 条候选），检索延迟直接翻倍 ——
 * 而默认 α 就是 0（没有评估基线前不上混合）。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("混合检索")
class RetrieverHybridTest {

    private static final long KB_ID = 9101L;
    private static final long OWNER_ID = 1001L;

    @Mock
    private ChunkVectorMapper chunkVectorMapper;
    @Mock
    private ChunkLexicalMapper chunkLexicalMapper;
    @Mock
    private RetrieveTraceMapper retrieveTraceMapper;
    @Mock
    private AgentKbBindingReadMapper bindingMapper;
    @Mock
    private KnowledgeBaseService knowledgeBaseService;
    @Mock
    private KnowledgeBaseMapper knowledgeBaseMapper;
    @Mock
    private DirectEmbedder directEmbedder;
    @Mock
    private ObjectProvider<EnvEmbedder> envEmbedderProvider;
    @Mock
    private RetrieveTraceWriter traceWriter;
    @Mock
    private PlatformTransactionManager transactionManager;

    private RetrieverServiceImpl service() {
        RetrieverServiceImpl service = new RetrieverServiceImpl(chunkVectorMapper, chunkLexicalMapper,
                new LexicalQuery(), new ScoreFusion(), bindingMapper,
                knowledgeBaseService, knowledgeBaseMapper, directEmbedder, envEmbedderProvider,
                traceWriter, transactionManager);
        ReflectionTestUtils.setField(service, "defaultMinScore", 0.0D);
        return service;
    }

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    private void loginUser(long userId) {
        var auth = new UsernamePasswordAuthenticationToken(
                String.valueOf(userId), null, List.of(new SimpleGrantedAuthority("ROLE_USER")));
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    private KnowledgeBaseEntity kb(BigDecimal hybridAlpha) {
        KnowledgeBaseEntity kb = new KnowledgeBaseEntity();
        kb.setId(KB_ID);
        kb.setName("测试库");
        kb.setStatus("ACTIVE");
        kb.setCreatedBy(OWNER_ID);
        kb.setEmbeddingModelId(77L);
        kb.setEmbeddingDim(3);
        kb.setHybridAlpha(hybridAlpha);
        return kb;
    }

    /** 向量路命中两条：chunk 1 向量分高，chunk 2 向量分略低 */
    private void stubVectorHits() {
        when(directEmbedder.embed(anyLong(), anyInt(), anyList()))
                .thenReturn(List.of(new float[]{0.1f, 0.2f, 0.3f}));
        when(chunkVectorMapper.search(any(), anyList(), any(), anyDouble(), anyInt(), anyInt()))
                .thenReturn(List.of(hitRow(1L, 0.10D), hitRow(2L, 0.20D)));
    }

    private ChunkVectorMapper.HitRow hitRow(long chunkId, double distance) {
        ChunkVectorMapper.HitRow row = new ChunkVectorMapper.HitRow();
        row.setChunkId(chunkId);
        row.setContent("正文 " + chunkId);
        row.setDocumentId(500L);
        row.setDocumentName("doc.pdf");
        row.setKbId(KB_ID);
        row.setKbName("测试库");
        row.setDistance(distance);
        return row;
    }

    private ChunkLexicalMapper.LexicalRow lexicalRow(long chunkId, int hitCount) {
        ChunkLexicalMapper.LexicalRow row = new ChunkLexicalMapper.LexicalRow();
        row.setChunkId(chunkId);
        row.setHitCount(hitCount);
        return row;
    }

    @Test
    @DisplayName("α=0（库级没配）→ 不执行词法 SQL，命中项没有融合分")
    void alphaZeroSkipsLexicalPath() {
        loginUser(OWNER_ID);
        when(knowledgeBaseMapper.selectById(KB_ID)).thenReturn(kb(null));
        stubVectorHits();

        RetrieveResultVO result = service().retrieveTest(KB_ID, new RetrieveTestDTO("退货政策", null, null));

        verify(chunkLexicalMapper, never()).search(any(), anyList(), anyInt());
        assertThat(result.hits()).allSatisfy(hit -> {
            assertThat(hit.fusedScore()).isNull();
            assertThat(hit.lexicalScore()).isNull();
        });
    }

    @Test
    @DisplayName("α=0 → 命中顺序与向量分一致（现网行为）")
    void alphaZeroKeepsVectorOrder() {
        loginUser(OWNER_ID);
        when(knowledgeBaseMapper.selectById(KB_ID)).thenReturn(kb(BigDecimal.ZERO));
        stubVectorHits();

        RetrieveResultVO result = service().retrieveTest(KB_ID, new RetrieveTestDTO("退货政策", null, null));

        assertThat(result.hits()).extracting(HitVO::chunkId).containsExactly("1", "2");
        assertThat(result.hits().get(0).score()).isGreaterThan(result.hits().get(1).score());
    }

    @Test
    @DisplayName("α>0 → 执行词法 SQL，命中项带融合分与词法分")
    void alphaPositiveRunsLexicalPath() {
        loginUser(OWNER_ID);
        when(knowledgeBaseMapper.selectById(KB_ID)).thenReturn(kb(new BigDecimal("0.50")));
        stubVectorHits();
        when(chunkLexicalMapper.search(eq(KB_ID), anyList(), anyInt()))
                .thenReturn(List.of(lexicalRow(1L, 1), lexicalRow(2L, 2)));

        RetrieveResultVO result = service().retrieveTest(KB_ID, new RetrieveTestDTO("退货政策", null, null));

        verify(chunkLexicalMapper).search(eq(KB_ID), anyList(), anyInt());
        assertThat(result.hits()).allSatisfy(hit -> {
            assertThat(hit.fusedScore()).isNotNull();
            assertThat(hit.lexicalScore()).isNotNull();
        });
    }

    @Test
    @DisplayName("α>0 → 词法命中的切片可以压过向量分更高的切片")
    void lexicalMatchWinsOverVectorScore() {
        loginUser(OWNER_ID);
        when(knowledgeBaseMapper.selectById(KB_ID)).thenReturn(kb(new BigDecimal("0.50")));
        stubVectorHits();
        // chunk 2 词法全命中，chunk 1 一个词都没命中
        when(chunkLexicalMapper.search(eq(KB_ID), anyList(), anyInt()))
                .thenReturn(List.of(lexicalRow(2L, 2)));

        RetrieveResultVO result = service().retrieveTest(KB_ID, new RetrieveTestDTO("退货政策", null, null));

        assertThat(result.hits()).extracting(HitVO::chunkId).containsExactly("2", "1");
    }

    @Test
    @DisplayName("α>0 → 词法独占候选扩召回（向量没命中的 chunk 也进输出，向量分按 0 计）")
    void lexicalOnlyCandidatesAreRecalled() {
        loginUser(OWNER_ID);
        when(knowledgeBaseMapper.selectById(KB_ID)).thenReturn(kb(new BigDecimal("0.50")));
        stubVectorHits();
        ChunkLexicalMapper.LexicalRow only = lexicalRow(9L, 2);
        only.setContent("只出现在词法路的正文");
        only.setDocumentId(500L);
        only.setDocumentName("doc.pdf");
        only.setKbId(KB_ID);
        only.setKbName("测试库");
        only.setPageStart(3);
        only.setPageEnd(3);
        when(chunkLexicalMapper.search(eq(KB_ID), anyList(), anyInt()))
                .thenReturn(List.of(lexicalRow(2L, 2), only));

        RetrieveResultVO result = service().retrieveTest(KB_ID, new RetrieveTestDTO("退货政策", null, null));

        // 词 = 退货/货政/政策 三个 bigram：词法分 = 命中词数 / 3
        // chunk 2 双路 0.5*0.667+0.5*0.8=0.833 排第一；
        // chunk 1 只向量 0.5*0+0.5*0.85=0.425 第二；chunk 9 词法独占 0.5*0.667≈0.333 第三
        assertThat(result.hits()).extracting(HitVO::chunkId)
                .containsExactly("2", "1", "9");
        HitVO hit9 = result.hits().get(2);
        assertThat(hit9.content()).isEqualTo("只出现在词法路的正文");
        assertThat(hit9.documentName()).isEqualTo("doc.pdf");
        assertThat(hit9.pageStart()).isEqualTo(3);
        // 词法独占：向量分按 0 计
        assertThat(hit9.score()).isZero();
        assertThat(hit9.lexicalScore()).isEqualTo(2.0D / 3.0D);
        assertThat(hit9.fusedScore()).isCloseTo(0.5D * 2.0D / 3.0D,
                org.assertj.core.data.Offset.offset(1e-9));
    }

    @Test
    @DisplayName("α=0 → 词法独占候选不进输出（扩召回只在混合检索时生效）")
    void alphaZeroExcludesLexicalOnlyCandidates() {
        loginUser(OWNER_ID);
        when(knowledgeBaseMapper.selectById(KB_ID)).thenReturn(kb(null));
        stubVectorHits();

        RetrieveResultVO result = service().retrieveTest(KB_ID, new RetrieveTestDTO("退货政策", null, null));

        verify(chunkLexicalMapper, never()).search(any(), anyList(), anyInt());
        assertThat(result.hits()).extracting(HitVO::chunkId).containsExactly("1", "2");
    }

    @Test
    @DisplayName("检索测试页的请求级 α 覆盖生效（库级 α=0 也会走词法路）")
    void requestLevelAlphaOverrideWorks() {
        loginUser(OWNER_ID);
        when(knowledgeBaseMapper.selectById(KB_ID)).thenReturn(kb(BigDecimal.ZERO));
        stubVectorHits();
        when(chunkLexicalMapper.search(eq(KB_ID), anyList(), anyInt()))
                .thenReturn(List.of(lexicalRow(1L, 1)));

        RetrieveResultVO result = service().retrieveTest(KB_ID,
                new RetrieveTestDTO("退货政策", null, null, 0.4D));

        verify(chunkLexicalMapper).search(eq(KB_ID), anyList(), anyInt());
        assertThat(result.hits().get(0).fusedScore()).isNotNull();
    }

    @Test
    @DisplayName("内部检索通道不接受请求级 α 覆盖（Agent 侧行为不可被外部改写）")
    void internalChannelIgnoresAlphaOverride() {
        loginUser(OWNER_ID);
        when(knowledgeBaseService.listActiveByIds(anyList())).thenReturn(List.of(kb(BigDecimal.ZERO)));
        stubVectorHits();

        service().retrieve(new RetrieveDTO("退货政策", List.of(String.valueOf(KB_ID)), null, null, null, null));

        verify(chunkLexicalMapper, never()).search(any(), anyList(), anyInt());
    }

    @Test
    @DisplayName("库里没有可拆的检索词（单字中文）→ 不查词法路，不报错")
    void singleCharQuerySkipsLexicalPath() {
        loginUser(OWNER_ID);
        when(knowledgeBaseMapper.selectById(KB_ID)).thenReturn(kb(new BigDecimal("0.50")));
        stubVectorHits();

        RetrieveResultVO result = service().retrieveTest(KB_ID, new RetrieveTestDTO("退", null, null));

        verify(chunkLexicalMapper, never()).search(any(), anyList(), anyInt());
        assertThat(result.returnedCount()).isEqualTo(2);
    }
}
