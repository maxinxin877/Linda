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
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * 建库时的向量维度选择。
 *
 * <p>场景：用户在建库页选了模型支持的其它维度档位（如 512），库必须按这个维度建，
 * 且后续检索能命中对应索引。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("建库向量维度")
class KnowledgeBaseCreateDimTest {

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

    /** 建库要写 created_by，必须先有登录态 */
    @BeforeEach
    void login() {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("9001", null, List.of()));
    }

    private KnowledgeBaseServiceImpl service() {
        return new KnowledgeBaseServiceImpl(knowledgeBaseMapper, kbStatsMapper,
                modelCatalogClient, documentService, envEmbedderProvider);
    }

    private void stubModel(String dimsCsv) {
        // 归属参数传当前用户（登录态 principal = 9001）
        when(modelCatalogClient.requireEmbeddingModel(MODEL_ID, 9001L)).thenReturn(
                new ModelCatalogClient.EmbeddingModel(MODEL_ID, "百炼", "text-embedding-v4",
                        "qwen", 1024, "active", "embedding", dimsCsv));
    }

    private CreateKbDTO dto(Integer dim) {
        return new CreateKbDTO("维度测试库-" + System.nanoTime(), "", String.valueOf(MODEL_ID),
                dim, null, null, null, null);
    }

    @Test
    @DisplayName("不指定维度时用模型默认维度")
    void defaultsToModelDim() {
        stubModel("256,512,1024,1536");
        KbVO vo = service().create(dto(null));
        assertThat(vo.embeddingDim()).isEqualTo(1024);
    }

    @Test
    @DisplayName("指定档位内的维度时按该维度建库")
    void usesRequestedDim() {
        stubModel("256,512,1024,1536");
        KbVO vo = service().create(dto(512));
        assertThat(vo.embeddingDim()).isEqualTo(512);

        ArgumentCaptor<KnowledgeBaseEntity> captor =
                ArgumentCaptor.forClass(KnowledgeBaseEntity.class);
        org.mockito.Mockito.verify(knowledgeBaseMapper).insert(captor.capture());
        assertThat(captor.getValue().getEmbeddingDim()).isEqualTo(512);
    }

    @Test
    @DisplayName("指定档位外的维度时拒绝建库")
    void rejectsUnsupportedDim() {
        stubModel("256,512,1024,1536");
        assertThatThrownBy(() -> service().create(dto(768)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("768");
    }

    @Test
    @DisplayName("模型没配档位时只接受默认维度")
    void rejectsWhenNoDimsConfigured() {
        stubModel(null);
        assertThatThrownBy(() -> service().create(dto(512)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("512");
    }
}
