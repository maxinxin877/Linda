package com.minicoze.server.knowledge.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.knowledge.dto.CreateKbDTO;
import com.minicoze.server.knowledge.entity.KnowledgeBaseEntity;
import com.minicoze.server.knowledge.mapper.KbStatsMapper;
import com.minicoze.server.knowledge.mapper.KnowledgeBaseMapper;
import com.minicoze.server.knowledge.service.DocumentService;
import com.minicoze.server.knowledge.service.ModelCatalogClient;
import com.minicoze.server.knowledge.service.impl.EnvEmbedder;
import com.minicoze.server.knowledge.vo.KbVO;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * 建库时落库级「单文档命中上限」。
 *
 * 背景：后端 V2.1.3 起就支持 {@code max_hits_per_document}，但建库入参
 * 一直没这个字段 —— 前端补了入口之后，如果建库还是收不到，用户在建库页
 * 填的值会静默丢失（界面显示已保存，库里是 NULL）。
 *
 * 所以这里锁两件事：
 * - 建库入参能带值，且真的写进 entity；
 * - 不传 = NULL（继承全局默认 2），不改存量库行为。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("建库单文档命中上限")
class KnowledgeBaseCreateMaxHitsTest {

    private static final long MODEL_ID = 9001L;

    @Mock
    private KnowledgeBaseMapper knowledgeBaseMapper;
    @Mock
    private KbStatsMapper kbStatsMapper;
    @Mock
    private ModelCatalogClient modelCatalogClient;
    @Mock
    private DocumentService documentService;
    @Mock
    private ObjectProvider<EnvEmbedder> envEmbedderProvider;

    @BeforeEach
    void login() {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("9001", null, List.of()));
    }

    private KnowledgeBaseServiceImpl service() {
        return new KnowledgeBaseServiceImpl(knowledgeBaseMapper, kbStatsMapper,
                modelCatalogClient, documentService, envEmbedderProvider);
    }

    private void stubModel() {
        when(modelCatalogClient.requireEmbeddingModel(MODEL_ID, 9001L)).thenReturn(
                new ModelCatalogClient.EmbeddingModel(MODEL_ID, "百炼", "text-embedding-v4",
                        "qwen", 1024, "active", "embedding", null));
    }

    private CreateKbDTO dto(Integer maxHits) {
        return new CreateKbDTO("限额测试库-" + System.nanoTime(), "", String.valueOf(MODEL_ID),
                null, null, null, null, null, null, null, null, maxHits);
    }

    @Test
    @DisplayName("建库时带上限会落库并回显")
    void persistsMaxHitsOnCreate() {
        stubModel();
        KbVO vo = service().create(dto(5));

        assertThat(vo.maxHitsPerDocument()).isEqualTo(5);

        ArgumentCaptor<KnowledgeBaseEntity> captor =
                ArgumentCaptor.forClass(KnowledgeBaseEntity.class);
        Mockito.verify(knowledgeBaseMapper).insert(captor.capture());
        assertThat(captor.getValue().getMaxHitsPerDocument()).isEqualTo(5);
    }

    @Test
    @DisplayName("不传上限时落 NULL（继承全局默认 2）")
    void nullMeansInheritGlobalDefault() {
        stubModel();
        KbVO vo = service().create(dto(null));

        assertThat(vo.maxHitsPerDocument()).isNull();

        ArgumentCaptor<KnowledgeBaseEntity> captor =
                ArgumentCaptor.forClass(KnowledgeBaseEntity.class);
        Mockito.verify(knowledgeBaseMapper).insert(captor.capture());
        assertThat(captor.getValue().getMaxHitsPerDocument()).isNull();
    }

    @Test
    @DisplayName("上限为 0 表示该库显式关闭限额，允许落库")
    void zeroMeansUnlimited() {
        stubModel();
        KbVO vo = service().create(dto(0));

        assertThat(vo.maxHitsPerDocument()).isZero();
    }

    @Test
    @DisplayName("上限越界时拒绝建库")
    void rejectsOutOfRange() {
        stubModel();
        assertThatThrownBy(() -> service().create(dto(51)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("51");
        assertThatThrownBy(() -> service().create(dto(-1)))
                .isInstanceOf(BusinessException.class);
    }
}
