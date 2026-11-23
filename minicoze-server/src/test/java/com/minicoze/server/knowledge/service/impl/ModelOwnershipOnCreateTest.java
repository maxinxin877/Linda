package com.minicoze.server.knowledge.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.knowledge.dto.CreateKbDTO;
import com.minicoze.server.knowledge.entity.KnowledgeBaseEntity;
import com.minicoze.server.knowledge.mapper.KbStatsMapper;
import com.minicoze.server.knowledge.mapper.KnowledgeBaseMapper;
import com.minicoze.server.knowledge.service.DocumentService;
import com.minicoze.server.knowledge.service.ModelCatalogClient;
import com.minicoze.server.modelmanagement.service.ModelConfigService;
import com.minicoze.server.modelmanagement.vo.ModelConfigPageVO;
import com.minicoze.server.modelmanagement.vo.ModelConfigVO;
import com.minicoze.server.security.CurrentUserHolder;
import java.util.HashMap;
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
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * 建库时引用的向量模型必须属于当前用户。
 *
 * <p>缺陷本体：{@code requireEmbeddingModel} 走的是「平台视角」目录查询
 * （{@code viewerId = null}，不过滤 {@code created_by}），所以任何登录用户
 * 都能在建库时填别人的模型 ID，把别人的模型绑到自己的库上。
 *
 * <p>危害有两层：
 * <ul>
 *   <li><b>安全</b>：等于用自己的库去花别人的模型额度；</li>
 *   <li><b>产品</b>：库主人之外的任何人打开该库时读不到模型（40401），
 *       详情页 / 检索页每次加载都报错。</li>
 * </ul>
 *
 * <p>修复口径：目录查询按 {@code viewerId = 当前用户} 过滤
 * （系统内置模型 {@code created_by = 0 / NULL} 仍然放行）。
 * 查不到时按「不存在或无权访问」处理，不区分两种成因 —— 区分开等于暴露模型存在性。
 *
 * <p>防错测试要点：桩必须让缺陷<b>真能发生</b>。归属过滤发生在 SQL 层
 * （{@code ModelConfigMapper.xml} 的 {@code createdBy != null} 分支），
 * 所以桩要复现过滤语义：viewerId 为 null 时全放行，非 null 时只放行
 * 「本人 + 系统内置」。否则测的就不是归属校验，而是「桩放过了什么」。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("建库模型归属校验")
class ModelOwnershipOnCreateTest {

    private static final long OWNER_ID = 7001L;
    private static final long OTHER_USER_ID = 7002L;
    private static final long MODEL_ID = 9001L;

    @Mock
    private ModelConfigService modelConfigService;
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

    /** 模型 ID → 归属者（模拟 SQL 层按 created_by 过滤的输入） */
    private final Map<Long, Long> catalog = new HashMap<>();

    @BeforeEach
    void setUp() {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(String.valueOf(OWNER_ID), null, List.of()));
        when(modelConfigService.list(any(), any(), any(), anyBoolean(), any(),
                anyInt(), anyInt(), any())).thenAnswer(inv -> {
            Long viewerId = inv.getArgument(7);
            List<ModelConfigVO> visible = catalog.entrySet().stream()
                    .filter(e -> viewerId == null
                            || e.getValue() == null
                            || e.getValue() == 0L
                            || e.getValue().equals(viewerId))
                    .map(e -> modelVo(e.getKey()))
                    .toList();
            return new ModelConfigPageVO(visible.size(), 1, 100, visible);
        });
    }

    @AfterEach
    void tearDown() {
        catalog.clear();
        SecurityContextHolder.clearContext();
    }

    private ModelManagementCatalogProvider provider() {
        return new ModelManagementCatalogProvider(modelConfigService);
    }

    private static ModelConfigVO modelVo(long id) {
        return new ModelConfigVO(String.valueOf(id), "qwen", "通义千问",
                "百炼", "text-embedding-v4", "embedding", 1024, null,
                null, null, "active", null, null, null);
    }

    @Test
    @DisplayName("引用他人模型的建库校验必须失败，且不泄露模型存在性")
    void rejectsOtherUsersModel() {
        catalog.put(MODEL_ID, OTHER_USER_ID);

        assertThatThrownBy(() -> provider().requireEmbeddingModel(MODEL_ID, OWNER_ID))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getCode())
                .isEqualTo(ErrorCode.MODEL_CONFIG_NOT_FOUND.getCode());
    }

    @Test
    @DisplayName("目录查询必须带上当前用户 id（不能是平台视角）")
    void queriesWithOwnerFilter() {
        catalog.put(MODEL_ID, OWNER_ID);

        provider().requireEmbeddingModel(MODEL_ID, OWNER_ID);

        ArgumentCaptor<Long> viewerCaptor = ArgumentCaptor.forClass(Long.class);
        verify(modelConfigService).list(any(), any(), any(), anyBoolean(), any(),
                anyInt(), anyInt(), viewerCaptor.capture());
        assertThat(viewerCaptor.getValue()).isEqualTo(OWNER_ID);
    }

    @Test
    @DisplayName("引用本人模型必须成功")
    void acceptsOwnModel() {
        catalog.put(MODEL_ID, OWNER_ID);

        ModelCatalogClient.EmbeddingModel result =
                provider().requireEmbeddingModel(MODEL_ID, OWNER_ID);

        assertThat(result.id()).isEqualTo(MODEL_ID);
        assertThat(result.modelName()).isEqualTo("text-embedding-v4");
    }

    @Test
    @DisplayName("系统内置模型（created_by = 0）仍然可用")
    void acceptsBuiltinModel() {
        catalog.put(MODEL_ID, 0L);

        ModelCatalogClient.EmbeddingModel result =
                provider().requireEmbeddingModel(MODEL_ID, OWNER_ID);

        assertThat(result.id()).isEqualTo(MODEL_ID);
    }

    @Test
    @DisplayName("内部通道（viewerId = null）仍走平台视角，不受归属限制")
    void internalCallerKeepsPlatformView() {
        catalog.put(MODEL_ID, OTHER_USER_ID);

        ModelCatalogClient.EmbeddingModel result =
                provider().requireEmbeddingModel(MODEL_ID, null);

        assertThat(result.id()).isEqualTo(MODEL_ID);
    }

    @Test
    @DisplayName("查不到时不得回落到「平台视角再查一次」—— 否则归属校验等于没做")
    void doesNotFallbackToPlatformView() {
        catalog.put(MODEL_ID, OTHER_USER_ID);

        assertThatThrownBy(() -> provider().requireEmbeddingModel(MODEL_ID, OWNER_ID))
                .isInstanceOf(BusinessException.class);

        // 只能按 owner 查一次；再查一次平台视角就等于漏掉了归属
        verify(modelConfigService, times(1)).list(
                any(), any(), any(), anyBoolean(), any(), anyInt(), anyInt(),
                org.mockito.ArgumentMatchers.eq(OWNER_ID));
        verify(modelConfigService, never()).list(
                any(), any(), any(), anyBoolean(), any(), anyInt(), anyInt(),
                org.mockito.ArgumentMatchers.eq(null));
    }

    @Test
    @DisplayName("建库链路必须把当前用户传下去（不能传 null 走平台视角）")
    void createPassesCurrentUserToCatalog() {
        // 建库服务侧：目录查询必须带当前用户 id
        KnowledgeBaseServiceImpl service = new KnowledgeBaseServiceImpl(
                knowledgeBaseMapper, kbStatsMapper, modelCatalogClient,
                documentService, envEmbedderProvider);
        when(knowledgeBaseMapper.countActiveByName(any(), any())).thenReturn(0L);
        when(modelCatalogClient.requireEmbeddingModel(eq(MODEL_ID), any())).thenReturn(
                new ModelCatalogClient.EmbeddingModel(MODEL_ID, "百炼", "text-embedding-v4",
                        "qwen", 1024, "active", "embedding", null));

        service.create(new CreateKbDTO("归属测试库-" + System.nanoTime(), "",
                String.valueOf(MODEL_ID), null, null, null, null, null));

        ArgumentCaptor<Long> viewerCaptor = ArgumentCaptor.forClass(Long.class);
        verify(modelCatalogClient).requireEmbeddingModel(eq(MODEL_ID), viewerCaptor.capture());
        assertThat(viewerCaptor.getValue()).isNotNull()
                .isEqualTo(CurrentUserHolder.requireUserId());
    }
}
