package com.minicoze.server.knowledge.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.knowledge.chunk.ChunkConfig;
import com.minicoze.server.knowledge.chunk.ChunkConfigResolver;
import com.minicoze.server.knowledge.dto.ChunkConfigDTO;
import com.minicoze.server.knowledge.entity.KnowledgeBaseEntity;
import com.minicoze.server.knowledge.entity.KnowledgeDocumentEntity;
import com.minicoze.server.knowledge.mapper.AgentKbBindingReadMapper;
import com.minicoze.server.knowledge.mapper.ChunkVectorMapper;
import com.minicoze.server.knowledge.mapper.KnowledgeBaseMapper;
import com.minicoze.server.knowledge.mapper.KnowledgeChunkMapper;
import com.minicoze.server.knowledge.mapper.KnowledgeDocumentMapper;
import com.minicoze.server.knowledge.service.ParseConfigResolver;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

/**
 * 切片配置的落库与优先级。
 *
 * 这组用例守的是「配置快照」这个语义：库级默认改了不能静默换掉存量文档的切法。
 * 一旦退化成「每次实时继承库级默认」，用户改了设置就会发现历史文档的切片全变了，
 * 而这些切片可能已经被手工编辑过。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("切片配置：落库与优先级")
class ChunkConfigPersistenceTest {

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
            assistant.setCurrentNamespace(ChunkConfigPersistenceTest.class.getName());
            TableInfoHelper.initTableInfo(assistant, KnowledgeDocumentEntity.class);
        }
        if (TableInfoHelper.getTableInfo(KnowledgeBaseEntity.class) == null) {
            MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
            assistant.setCurrentNamespace(ChunkConfigPersistenceTest.class.getName() + "#kb");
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

    private KnowledgeBaseEntity kb(Long id, Long owner, Map<String, Object> chunkConfig) {
        KnowledgeBaseEntity kb = new KnowledgeBaseEntity();
        kb.setId(id);
        kb.setName("kb");
        kb.setStatus("ACTIVE");
        kb.setCreatedBy(owner);
        kb.setChunkConfig(chunkConfig);
        return kb;
    }

    private KnowledgeDocumentEntity doc(Long id, Long kbId, String status, Map<String, Object> snapshot) {
        KnowledgeDocumentEntity doc = new KnowledgeDocumentEntity();
        doc.setId(id);
        doc.setKbId(kbId);
        doc.setStatus(status);
        doc.setCreatedBy(9001L);
        doc.setChunkConfig(snapshot);
        doc.setFileType("md");
        doc.setFileUrl("http://localhost/f.md");
        return doc;
    }

    private Map<String, Object> configMap(String strategy, int size, int overlap, String boundary) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("strategy", strategy);
        map.put("chunkSize", size);
        map.put("overlap", overlap);
        map.put("boundary", boundary);
        return map;
    }

    @Test
    @DisplayName("登记：不传配置时落库级默认的快照")
    void registerUsesKbDefaultAsSnapshot() {
        login(9001L);
        when(knowledgeBaseMapper.selectById(5L)).thenReturn(kb(5L, 9001L,
                configMap("custom", 800, 100, "sentence")));
        when(fileFetcher.fetch(any())).thenReturn("# 标题\n\n正文。".getBytes());

        service().register(5L, new com.minicoze.server.knowledge.dto.RegisterDocDTO(
                "1900000000000000001", "f.md", "http://localhost/f.md", null));

        ArgumentCaptor<KnowledgeDocumentEntity> captor =
                ArgumentCaptor.forClass(KnowledgeDocumentEntity.class);
        verify(documentMapper).insert((KnowledgeDocumentEntity) captor.capture());
        Map<String, Object> snapshot = captor.getValue().getChunkConfig();
        assertThat(snapshot).containsEntry("strategy", "custom")
                .containsEntry("chunkSize", 800)
                .containsEntry("overlap", 100)
                .containsEntry("boundary", "sentence");
    }

    @Test
    @DisplayName("登记：请求配置优先于库级默认")
    void registerRequestBeatsKbDefault() {
        login(9001L);
        when(knowledgeBaseMapper.selectById(5L)).thenReturn(kb(5L, 9001L,
                configMap("custom", 800, 100, "sentence")));
        when(fileFetcher.fetch(any())).thenReturn("# 标题\n\n正文。".getBytes());

        service().register(5L, new com.minicoze.server.knowledge.dto.RegisterDocDTO(
                "1900000000000000001", "f.md", "http://localhost/f.md",
                new ChunkConfigDTO("markdown", null, null, null)));

        ArgumentCaptor<KnowledgeDocumentEntity> captor =
                ArgumentCaptor.forClass(KnowledgeDocumentEntity.class);
        verify(documentMapper).insert((KnowledgeDocumentEntity) captor.capture());
        assertThat(captor.getValue().getChunkConfig()).containsEntry("strategy", "markdown");
    }

    @Test
    @DisplayName("登记：非法参数当场 40000，不落库")
    void registerRejectsIllegalConfig() {
        login(9001L);
        when(knowledgeBaseMapper.selectById(5L)).thenReturn(kb(5L, 9001L, null));

        assertThatThrownBy(() -> service().register(5L,
                new com.minicoze.server.knowledge.dto.RegisterDocDTO(
                        "1900000000000000001", "f.md", "http://localhost/f.md",
                        new ChunkConfigDTO("default", 800, null, null))))
                .isInstanceOf(BusinessException.class)
                .satisfies(e -> assertThat(((BusinessException) e).getErrorCode())
                        .isEqualTo(ErrorCode.PARAM_INVALID));

        verify(documentMapper, never()).insert(any(KnowledgeDocumentEntity.class));
    }

    @Test
    @DisplayName("reparse：不传配置时沿用原快照（不被库级默认覆盖）")
    void reparseKeepsSnapshotWhenConfigAbsent() {
        login(9001L);
        when(documentMapper.selectById(7L)).thenReturn(doc(7L, 5L, "READY",
                configMap("custom", 300, 30, "paragraph")));
        when(knowledgeBaseMapper.selectById(5L)).thenReturn(kb(5L, 9001L,
                configMap("custom", 800, 100, "sentence")));

        service().reparse(7L, true, null);

        ArgumentCaptor<KnowledgeDocumentEntity> captor =
                ArgumentCaptor.forClass(KnowledgeDocumentEntity.class);
        verify(documentMapper).update(captor.capture(), any());
        Map<String, Object> snapshot = captor.getValue().getChunkConfig();
        assertThat(snapshot).containsEntry("strategy", "custom")
                .containsEntry("chunkSize", 300)
                .containsEntry("boundary", "paragraph");
    }

    @Test
    @DisplayName("reparse：传了配置就用请求的，并刷新快照")
    void reparseWithConfigOverridesSnapshot() {
        login(9001L);
        when(documentMapper.selectById(7L)).thenReturn(doc(7L, 5L, "READY",
                configMap("custom", 300, 30, "paragraph")));
        when(knowledgeBaseMapper.selectById(5L)).thenReturn(kb(5L, 9001L, null));

        service().reparse(7L, true, new ChunkConfigDTO("custom", 600, 60, "sentence"));

        ArgumentCaptor<KnowledgeDocumentEntity> captor =
                ArgumentCaptor.forClass(KnowledgeDocumentEntity.class);
        verify(documentMapper).update(captor.capture(), any());
        Map<String, Object> snapshot = captor.getValue().getChunkConfig();
        assertThat(snapshot).containsEntry("chunkSize", 600)
                .containsEntry("overlap", 60)
                .containsEntry("boundary", "sentence");
    }

    @Test
    @DisplayName("reparse：READY 文档未确认 → 44002，不动数据")
    void reparseReadyRequiresConfirmation() {
        login(9001L);
        when(documentMapper.selectById(7L)).thenReturn(doc(7L, 5L, "READY", null));
        when(knowledgeBaseMapper.selectById(5L)).thenReturn(kb(5L, 9001L, null));

        assertThatThrownBy(() -> service().reparse(7L, false, null))
                .isInstanceOf(BusinessException.class)
                .satisfies(e -> assertThat(((BusinessException) e).getErrorCode())
                        .isEqualTo(ErrorCode.DOCUMENT_STATUS_ILLEGAL));

        verify(documentMapper, never()).update(any(), any());
    }

    @Test
    @DisplayName("reparse：解析中状态 → 44002（Job 在途，不能插切片）")
    void reparseRejectsInFlightStatus() {
        login(9001L);
        when(documentMapper.selectById(7L)).thenReturn(doc(7L, 5L, "PARSING", null));
        when(knowledgeBaseMapper.selectById(5L)).thenReturn(kb(5L, 9001L, null));

        assertThatThrownBy(() -> service().reparse(7L, true, null))
                .isInstanceOf(BusinessException.class)
                .satisfies(e -> assertThat(((BusinessException) e).getErrorCode())
                        .isEqualTo(ErrorCode.DOCUMENT_STATUS_ILLEGAL));
    }

    @Test
    @DisplayName("解析器优先级：请求 > 文档快照 > 库级默认 > 全局默认")
    void resolverPriorityChain() {
        ChunkConfigResolver resolver = new ChunkConfigResolver();
        Map<String, Object> kbDefault = configMap("custom", 800, 100, "sentence");
        Map<String, Object> snapshot = configMap("custom", 300, 30, "paragraph");

        // 请求优先
        ChunkConfig requested = ChunkConfig.resolve("markdown", null, null, null);
        assertThat(resolver.resolveForReparse(requested, snapshot, kbDefault)).isEqualTo(requested);
        // 快照优先于库级默认
        assertThat(resolver.resolveForReparse(null, snapshot, kbDefault).chunkSize()).isEqualTo(300);
        // 库级默认兜底
        assertThat(resolver.resolveForReparse(null, null, kbDefault).chunkSize()).isEqualTo(800);
        // 全局默认兜底
        assertThat(resolver.resolveForReparse(null, null, null).chunkSize()).isEqualTo(500);
        // 登记时没有快照这一层
        assertThat(resolver.resolveForRegister(null, kbDefault).chunkSize()).isEqualTo(800);
        assertThat(resolver.resolveForRegister(null, null).chunkSize()).isEqualTo(500);
    }

    @Test
    @DisplayName("库级默认：写库时存的是解析后的最终值")
    void kbDefaultStoresResolvedConfig() {
        login(9001L);
        when(knowledgeBaseMapper.selectById(5L)).thenReturn(kb(5L, 9001L, null));

        new KnowledgeBaseServiceImpl(knowledgeBaseMapper, null, null, null, null)
                .updateChunkConfig(5L, new ChunkConfigDTO("custom", 700, 70, "paragraph"));

        ArgumentCaptor<KnowledgeBaseEntity> captor =
                ArgumentCaptor.forClass(KnowledgeBaseEntity.class);
        verify(knowledgeBaseMapper).update(captor.capture(), any());
        assertThat(captor.getValue().getChunkConfig())
                .containsEntry("strategy", "custom")
                .containsEntry("chunkSize", 700)
                .containsEntry("overlap", 70)
                .containsEntry("boundary", "paragraph");
    }

    @Test
    @DisplayName("库级默认：非法档位参数 → 40000，不写库")
    void kbDefaultRejectsIllegalConfig() {
        login(9001L);
        when(knowledgeBaseMapper.selectById(5L)).thenReturn(kb(5L, 9001L, null));

        assertThatThrownBy(() -> new KnowledgeBaseServiceImpl(
                knowledgeBaseMapper, null, null, null, null)
                .updateChunkConfig(5L, new ChunkConfigDTO("markdown", 700, null, null)))
                .isInstanceOf(BusinessException.class)
                .satisfies(e -> assertThat(((BusinessException) e).getErrorCode())
                        .isEqualTo(ErrorCode.PARAM_INVALID));

        verify(knowledgeBaseMapper, never()).update(any(), any());
    }

    @Test
    @DisplayName("库级默认：他人的库 → 44001，不写库")
    void kbDefaultRejectsOtherOwner() {
        login(9001L);
        when(knowledgeBaseMapper.selectById(5L)).thenReturn(kb(5L, 9002L, null));

        assertThatThrownBy(() -> new KnowledgeBaseServiceImpl(
                knowledgeBaseMapper, null, null, null, null)
                .updateChunkConfig(5L, new ChunkConfigDTO("custom", 700, 70, "paragraph")))
                .isInstanceOf(BusinessException.class)
                .satisfies(e -> assertThat(((BusinessException) e).getErrorCode())
                        .isEqualTo(ErrorCode.KNOWLEDGE_BASE_NOT_FOUND));

        verify(knowledgeBaseMapper, never()).update(any(), any());
    }
}
