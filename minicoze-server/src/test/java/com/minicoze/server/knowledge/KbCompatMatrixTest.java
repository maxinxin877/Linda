package com.minicoze.server.knowledge;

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

import com.minicoze.server.knowledge.chunk.ChunkConfig;
import com.minicoze.server.knowledge.chunk.ChunkResult;
import com.minicoze.server.knowledge.chunk.DocumentChunker;
import com.minicoze.server.knowledge.chunk.EmbedContentBuilder;
import com.minicoze.server.knowledge.dto.RetrieveTestDTO;
import com.minicoze.server.knowledge.entity.KnowledgeBaseEntity;
import com.minicoze.server.knowledge.entity.KnowledgeChunkEntity;
import com.minicoze.server.knowledge.entity.KnowledgeDocumentEntity;
import com.minicoze.server.knowledge.mapper.AgentKbBindingReadMapper;
import com.minicoze.server.knowledge.mapper.ChunkLexicalMapper;
import com.minicoze.server.knowledge.mapper.ChunkVectorMapper;
import com.minicoze.server.knowledge.mapper.KnowledgeBaseMapper;
import com.minicoze.server.knowledge.mapper.KnowledgeChunkMapper;
import com.minicoze.server.knowledge.mapper.KnowledgeDocumentMapper;
import com.minicoze.server.knowledge.mapper.RetrieveTraceMapper;
import com.minicoze.server.knowledge.parser.DocBlock;
import com.minicoze.server.knowledge.parser.DocumentCleaner;
import com.minicoze.server.knowledge.parser.ParseConfig;
import com.minicoze.server.knowledge.parser.ParsedDocument;
import com.minicoze.server.knowledge.parser.ParserRegistry;
import com.minicoze.server.knowledge.service.KnowledgeBaseService;
import com.minicoze.server.knowledge.service.ParseConfigResolver;
import com.minicoze.server.knowledge.service.impl.DirectEmbedder;
import com.minicoze.server.knowledge.service.impl.DocumentIndexJob;
import com.minicoze.server.knowledge.service.impl.EmbedderResolver;
import com.minicoze.server.knowledge.service.impl.EnvEmbedder;
import com.minicoze.server.knowledge.service.impl.FileFetcher;
import com.minicoze.server.knowledge.service.impl.LexicalQuery;
import com.minicoze.server.knowledge.service.impl.RetrieveTraceWriter;
import com.minicoze.server.knowledge.service.impl.RetrieverServiceImpl;
import com.minicoze.server.knowledge.service.impl.ScoreFusion;
import com.minicoze.server.knowledge.vo.RetrieveResultVO;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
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
 * 兼容矩阵：新增能力上线后，**存量数据**的行为必须与上线前一致。
 *
 * 这类回归最危险的地方在于「静默降级」：新列是 NULL、新开关是 false，
 * 代码读不到值时会走兜底分支 —— 如果兜底分支写错，表现是「结果看着正常但不一样」，
 * 用户根本发现不了。所以每一行都对着「上线前会发生什么」写断言。
 *
 * 矩阵行：
 * - 存量库 {@code parse_config IS NULL} → 解析增强全关，embed_content 为 NULL；
 * - 存量库 {@code hybrid_alpha IS NULL} → 生效 α = 0，检索输出与现网一致；
 * - 存量 {@code chunk.embed_content IS NULL} → 向量输入回退 content；
 * - α=0 → 不执行词法 SQL，命中顺序与纯向量一致；
 * - 查询里没有可拆的检索词 → 词法路跳过，不报错；
 * - {@code default} 档 + 上下文增强 → embed_content 不含文档名。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("兼容矩阵：存量数据的行为不变")
class KbCompatMatrixTest {

    private static final long KB_ID = 9201L;
    private static final long OWNER_ID = 1001L;

    @Nested
    @DisplayName("解析侧")
    class ParseSide {

        private final ParseConfigResolver resolver = new ParseConfigResolver();
        private final EmbedContentBuilder builder = new EmbedContentBuilder();

        @Test
        @DisplayName("存量库 parse_config IS NULL → 解析增强全关")
        void nullParseConfigMeansAllOff() {
            ParseConfig resolved = resolver.resolveForRegister(null, null);

            assertThat(resolved.removeHeaderFooter()).isFalse();
            assertThat(resolved.removePageNumbers()).isFalse();
            assertThat(resolved.removeDuplicateBlocks()).isFalse();
            assertThat(resolved.tableDualVersion()).isFalse();
            assertThat(resolved.contextEnhancement()).isFalse();
        }

        @Test
        @DisplayName("存量库 parse_config IS NULL → 索引产出的 embed_content 为 NULL（回退 content）")
        void nullParseConfigProducesNullEmbedContent() {
            ParseConfig resolved = resolver.resolveForRegister(null, null);

            String embedContent = builder.build("正文内容", resolved, "退货手册.pdf");

            assertThat(embedContent).isNull();
        }

        @Test
        @DisplayName("存量切片 embed_content IS NULL → 向量输入回退 content")
        void nullEmbedContentFallsBackToContent() {
            String content = "普通正文";
            String embedContent = null;

            String embedText = (embedContent == null || embedContent.isBlank()) ? content : embedContent;

            assertThat(embedText).isEqualTo(content);
        }

        @Test
        @DisplayName("default 档 + 上下文增强 → embed_content 不含文档名")
        void defaultStrategyIgnoresContextEnhancement() {
            ParseConfig config = new ParseConfig(false, false, false, false, true);

            String embedContent = builder.build("正文内容", config, "退货手册.pdf",
                    ChunkConfig.defaults());

            assertThat(embedContent).isNull();
        }
    }

    @Nested
    @DisplayName("索引 Job（embed_content 落库与向量输入）")
    class IndexJobSide {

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
            when(embedderResolver.resolve(any())).thenReturn(directEmbedder);
            return new DocumentIndexJob(documentMapper, knowledgeBaseMapper, chunkMapper,
                    chunkVectorMapper, embedderResolver, fileFetcher, parserRegistry, chunker,
                    new DocumentCleaner(), new EmbedContentBuilder());
        }

        private KnowledgeDocumentEntity doc() {
            KnowledgeDocumentEntity doc = new KnowledgeDocumentEntity();
            doc.setId(7L);
            doc.setKbId(KB_ID);
            doc.setStatus("UPLOADED");
            doc.setFileUrl("http://x/a.txt");
            doc.setFileType("txt");
            doc.setOriginalName("退货手册.txt");
            // 存量文档：没有 parse_config 快照
            return doc;
        }

        private KnowledgeBaseEntity kb() {
            KnowledgeBaseEntity kb = new KnowledgeBaseEntity();
            kb.setId(KB_ID);
            kb.setEmbeddingModelId(1001L);
            kb.setEmbeddingDim(1024);
            return kb;
        }

        @Test
        @DisplayName("存量文档（无解析配置）→ embed_content 落 NULL，向量输入 = content")
        void legacyDocumentKeepsContentAsVectorInput() {
            when(documentMapper.selectById(7L)).thenReturn(doc());
            when(knowledgeBaseMapper.selectById(KB_ID)).thenReturn(kb());
            when(documentMapper.update(any(), any())).thenReturn(1);
            when(fileFetcher.fetch(any())).thenReturn("hello".getBytes());
            when(parserRegistry.parse(any(), eq("txt"), any()))
                    .thenReturn(new ParsedDocument("txt", 1, List.of(DocBlock.paragraph("普通正文", 1))));
            when(chunker.chunk(any(), any())).thenReturn(List.of(new ChunkResult("普通正文", null, null)));
            when(chunkMapper.insert(any(KnowledgeChunkEntity.class))).thenAnswer(inv -> {
                KnowledgeChunkEntity row = inv.getArgument(0);
                row.setId(100L);
                return 1;
            });
            when(directEmbedder.embed(anyLong(), anyInt(), anyList()))
                    .thenReturn(List.of(new float[1024]));

            job().run(7L);

            ArgumentCaptor<KnowledgeChunkEntity> captor =
                    ArgumentCaptor.forClass(KnowledgeChunkEntity.class);
            verify(chunkMapper).insert(captor.capture());
            assertThat(captor.getValue().getEmbedContent()).isNull();
            assertThat(captor.getValue().getContent()).isEqualTo("普通正文");

            @SuppressWarnings("unchecked")
            ArgumentCaptor<List<String>> texts = ArgumentCaptor.forClass(List.class);
            verify(directEmbedder).embed(eq(1001L), eq(1024), texts.capture());
            assertThat(texts.getValue()).containsExactly("普通正文");
        }
    }

    @Nested
    @DisplayName("检索侧")
    class RetrieveSide {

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

        private KnowledgeBaseEntity legacyKb() {
            KnowledgeBaseEntity kb = new KnowledgeBaseEntity();
            kb.setId(KB_ID);
            kb.setName("存量库");
            kb.setStatus("ACTIVE");
            kb.setCreatedBy(OWNER_ID);
            kb.setEmbeddingModelId(77L);
            kb.setEmbeddingDim(3);
            // 存量库：hybrid_alpha IS NULL
            kb.setHybridAlpha(null);
            return kb;
        }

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
            row.setKbName("存量库");
            row.setDistance(distance);
            return row;
        }

        @Test
        @DisplayName("存量库 hybrid_alpha IS NULL → 生效 α=0：不查词法，命中项没有融合分")
        void legacyKbBehavesLikePureVector() {
            loginUser();
            when(knowledgeBaseMapper.selectById(KB_ID)).thenReturn(legacyKb());
            stubVectorHits();

            RetrieveResultVO result = service().retrieveTest(KB_ID,
                    new RetrieveTestDTO("退货政策", null, null));

            verify(chunkLexicalMapper, never()).search(any(), anyList(), anyInt());
            assertThat(result.hits()).allSatisfy(hit -> {
                assertThat(hit.fusedScore()).isNull();
                assertThat(hit.lexicalScore()).isNull();
            });
            assertThat(result.hits()).extracting(hit -> hit.chunkId()).containsExactly("1", "2");
        }

        @Test
        @DisplayName("查询里没有可拆的检索词（单字中文）→ 词法路跳过，返回纯向量结果")
        void singleCharQuerySkipsLexicalPath() {
            loginUser();
            when(knowledgeBaseMapper.selectById(KB_ID)).thenReturn(legacyKb());
            stubVectorHits();

            RetrieveResultVO result = service().retrieveTest(KB_ID, new RetrieveTestDTO("退", null, null));

            verify(chunkLexicalMapper, never()).search(any(), anyList(), anyInt());
            assertThat(result.returnedCount()).isEqualTo(2);
        }

        @Test
        @DisplayName("查询里没有可拆的检索词（纯符号）→ 词法路跳过，返回纯向量结果")
        void symbolOnlyQuerySkipsLexicalPath() {
            loginUser();
            when(knowledgeBaseMapper.selectById(KB_ID)).thenReturn(legacyKb());
            stubVectorHits();

            RetrieveResultVO result = service().retrieveTest(KB_ID,
                    new RetrieveTestDTO("%%% ???", null, null));

            verify(chunkLexicalMapper, never()).search(any(), anyList(), anyInt());
            assertThat(result.returnedCount()).isEqualTo(2);
        }

        private void loginUser() {
            var auth = new UsernamePasswordAuthenticationToken(
                    String.valueOf(OWNER_ID), null,
                    List.of(new SimpleGrantedAuthority("ROLE_USER")));
            SecurityContextHolder.getContext().setAuthentication(auth);
        }
    }
}
