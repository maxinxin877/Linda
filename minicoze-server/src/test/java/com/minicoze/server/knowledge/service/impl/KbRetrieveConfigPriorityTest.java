package com.minicoze.server.knowledge.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.when;

import com.minicoze.server.knowledge.entity.AgentKbBindingEntity;
import com.minicoze.server.knowledge.entity.KnowledgeBaseEntity;
import com.minicoze.server.knowledge.mapper.AgentKbBindingReadMapper;
import com.minicoze.server.knowledge.mapper.ChunkVectorMapper;
import com.minicoze.server.knowledge.mapper.KnowledgeBaseMapper;
import com.minicoze.server.knowledge.service.KnowledgeBaseService;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * 库级检索配置的优先级链。
 *
 * <p>生效顺序：请求显式参数 > Agent 绑定行 > 库级配置 > 全局默认。
 *
 * <p>🔴 为什么库级夹在绑定行和全局默认之间：绑定行是「这个 Agent 用这个库时
 * 的参数」，语义上更具体，应该压过库的通用默认；全局默认是兜底，库级一旦配了
 * 就不该再被全局压住。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("库级检索配置优先级")
class KbRetrieveConfigPriorityTest {

    private static final long KB_ID = 7001L;

    @Mock
    private ChunkVectorMapper chunkVectorMapper;
    @Mock
    private AgentKbBindingReadMapper bindingMapper;
    @Mock
    private KnowledgeBaseService knowledgeBaseService;
    @Mock
    private KnowledgeBaseMapper knowledgeBaseMapper;
    @Mock
    private PlatformTransactionManager transactionManager;

    @InjectMocks
    private RetrieverServiceImpl retriever;

    /** 构造一个库实体 */
    private KnowledgeBaseEntity kb(Integer defaultTopK, Double defaultThreshold) {
        KnowledgeBaseEntity kb = new KnowledgeBaseEntity();
        kb.setId(KB_ID);
        kb.setName("测试库");
        kb.setEmbeddingModel("text-embedding-v4");
        kb.setEmbeddingDim(1024);
        kb.setStatus("ACTIVE");
        kb.setDefaultTopK(defaultTopK);
        kb.setDefaultScoreThreshold(
                defaultThreshold == null ? null : BigDecimal.valueOf(defaultThreshold));
        return kb;
    }

    /** 构造一条绑定行 */
    private AgentKbBindingEntity binding(Integer topK, Double threshold) {
        AgentKbBindingEntity binding = new AgentKbBindingEntity();
        binding.setAgentId(1L);
        binding.setKnowledgeBaseId(KB_ID);
        binding.setEnabled(true);
        binding.setTopK(topK);
        binding.setScoreThreshold(threshold == null ? null : BigDecimal.valueOf(threshold));
        return binding;
    }

    /** 反射调 private resolveKbParams */
    @SuppressWarnings("unchecked")
    private Map<Long, Object> resolveKbParams(List<KnowledgeBaseEntity> kbs,
                                               List<AgentKbBindingEntity> bindings,
                                               int requestedTopK,
                                               double requestedMinScore) throws Exception {
        Method method = RetrieverServiceImpl.class.getDeclaredMethod(
                "resolveKbParams", List.class, List.class, int.class, double.class);
        method.setAccessible(true);
        return (Map<Long, Object>) method.invoke(retriever, kbs, bindings, requestedTopK, requestedMinScore);
    }

    private int topKOf(Map<Long, Object> params, long kbId) throws Exception {
        Object p = params.get(kbId);
        Method m = p.getClass().getDeclaredMethod("topK");
        m.setAccessible(true);
        return (int) m.invoke(p);
    }

    private double minScoreOf(Map<Long, Object> params, long kbId) throws Exception {
        Object p = params.get(kbId);
        Method m = p.getClass().getDeclaredMethod("minScore");
        m.setAccessible(true);
        return (double) m.invoke(p);
    }

    @Test
    @DisplayName("都没配时用全局默认（topK 5 / 阈值 0.35）")
    void fallsBackToGlobalDefault() throws Exception {
        ReflectionTestUtils.setField(retriever, "defaultMinScore", 0.35);
        Map<Long, Object> params = resolveKbParams(List.of(kb(null, null)), List.of(), 0, -1);

        assertThat(topKOf(params, KB_ID)).isEqualTo(5);
        assertThat(minScoreOf(params, KB_ID)).isEqualTo(0.35);
    }

    @Test
    @DisplayName("只有库级时用库级值")
    void usesKbLevelWhenOnlyKbConfigured() throws Exception {
        ReflectionTestUtils.setField(retriever, "defaultMinScore", 0.35);
        Map<Long, Object> params = resolveKbParams(List.of(kb(8, 0.5)), List.of(), 0, -1);

        assertThat(topKOf(params, KB_ID)).isEqualTo(8);
        assertThat(minScoreOf(params, KB_ID)).isEqualTo(0.5);
    }

    @Test
    @DisplayName("绑定行压过库级")
    void bindingOverridesKbLevel() throws Exception {
        ReflectionTestUtils.setField(retriever, "defaultMinScore", 0.35);
        Map<Long, Object> params = resolveKbParams(
                List.of(kb(8, 0.5)), List.of(binding(3, 0.2)), 0, -1);

        assertThat(topKOf(params, KB_ID)).isEqualTo(3);
        assertThat(minScoreOf(params, KB_ID)).isEqualTo(0.2);
    }

    @Test
    @DisplayName("请求显式参数压过绑定行和库级")
    void requestOverridesEverything() throws Exception {
        ReflectionTestUtils.setField(retriever, "defaultMinScore", 0.35);
        Map<Long, Object> params = resolveKbParams(
                List.of(kb(8, 0.5)), List.of(binding(3, 0.2)), 15, 0.9);

        assertThat(topKOf(params, KB_ID)).isEqualTo(15);
        assertThat(minScoreOf(params, KB_ID)).isEqualTo(0.9);
    }

    @Test
    @DisplayName("绑定行只设了一半时，另一半仍走库级")
    void partialBindingFallsBackToKbLevel() throws Exception {
        ReflectionTestUtils.setField(retriever, "defaultMinScore", 0.35);
        // 绑定行只设了 topK，没设阈值
        Map<Long, Object> params = resolveKbParams(
                List.of(kb(8, 0.5)), List.of(binding(3, null)), 0, -1);

        assertThat(topKOf(params, KB_ID)).isEqualTo(3);
        assertThat(minScoreOf(params, KB_ID)).isEqualTo(0.5);
    }

    @Test
    @DisplayName("库级 topK 为空时阈值仍走库级")
    void nullKbTopKStillUsesKbThreshold() throws Exception {
        ReflectionTestUtils.setField(retriever, "defaultMinScore", 0.35);
        Map<Long, Object> params = resolveKbParams(List.of(kb(null, 0.42)), List.of(), 0, -1);

        assertThat(topKOf(params, KB_ID)).isEqualTo(5);
        assertThat(minScoreOf(params, KB_ID)).isEqualTo(0.42);
    }
}
