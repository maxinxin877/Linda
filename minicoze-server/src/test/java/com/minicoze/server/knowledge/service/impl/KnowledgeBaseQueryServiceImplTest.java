package com.minicoze.server.knowledge.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.knowledge.entity.KnowledgeBaseEntity;
import com.minicoze.server.knowledge.service.KnowledgeBaseService;
import com.minicoze.server.knowledge.vo.KbBriefVO;
import java.util.ArrayList;
import java.util.List;
import org.mockito.ArgumentCaptor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 对话模块内部调用「查可用知识库」的契约回归（docs/knowledge-query-contract.md §3 语义表）。
 *
 * <p>🔴 这里的每条断言都是<b>跨模块契约</b>，对话模块（核心E）按此编码：
 * 静默跳过、顺序一致、去重保序这三条一旦变了，对话侧拼上下文就会漏库或重复。
 */
@DisplayName("知识库只读查询契约")
class KnowledgeBaseQueryServiceImplTest {

    private KnowledgeBaseService knowledgeBaseService;
    private KnowledgeBaseQueryServiceImpl service;

    @BeforeEach
    void setUp() {
        knowledgeBaseService = mock(KnowledgeBaseService.class);
        service = new KnowledgeBaseQueryServiceImpl(knowledgeBaseService);
    }

    private static KnowledgeBaseEntity kb(long id, String name, String description) {
        KnowledgeBaseEntity entity = new KnowledgeBaseEntity();
        entity.setId(id);
        entity.setName(name);
        entity.setDescription(description);
        return entity;
    }

    @SuppressWarnings("unchecked")
    private List<Long> capturedIds() {
        ArgumentCaptor<List<Long>> captor = ArgumentCaptor.forClass(List.class);
        verify(knowledgeBaseService).listActiveByIds(captor.capture());
        return captor.getValue();
    }

    @Test
    @DisplayName("null 入参 → 返回空列表且不查库")
    void nullInput() {
        assertThat(service.listAvailableByIds(null)).isEmpty();
        verify(knowledgeBaseService, never()).listActiveByIds(anyList());
    }

    @Test
    @DisplayName("空入参 → 返回空列表且不查库")
    void emptyInput() {
        assertThat(service.listAvailableByIds(List.of())).isEmpty();
        verify(knowledgeBaseService, never()).listActiveByIds(anyList());
    }

    @Test
    @DisplayName("全部为 null 元素 → 返回空列表且不查库")
    void allNullElements() {
        List<Long> ids = new ArrayList<>();
        ids.add(null);
        ids.add(null);

        assertThat(service.listAvailableByIds(ids)).isEmpty();
        verify(knowledgeBaseService, never()).listActiveByIds(anyList());
    }

    @Test
    @DisplayName("超过 50 个 id → 40000 PARAM_INVALID")
    void tooManyIds() {
        List<Long> ids = new ArrayList<>();
        for (long i = 0; i < 51; i++) {
            ids.add(i);
        }

        assertThatThrownBy(() -> service.listAvailableByIds(ids))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.PARAM_INVALID));
        verify(knowledgeBaseService, never()).listActiveByIds(anyList());
    }

    @Test
    @DisplayName("恰好 50 个 id → 放行")
    void exactlyMaxIds() {
        List<Long> ids = new ArrayList<>();
        for (long i = 0; i < 50; i++) {
            ids.add(i);
        }
        when(knowledgeBaseService.listActiveByIds(anyList())).thenReturn(List.of());

        assertThat(service.listAvailableByIds(ids)).isEmpty();
        verify(knowledgeBaseService).listActiveByIds(anyList());
    }

    @Test
    @DisplayName("null 元素被跳过，剩余 id 照常查询")
    void nullElementsSkipped() {
        List<Long> ids = new ArrayList<>();
        ids.add(300L);
        ids.add(null);
        ids.add(301L);
        when(knowledgeBaseService.listActiveByIds(anyList()))
                .thenReturn(List.of(kb(300L, "规章制度库", "员工手册"), kb(301L, "产品资料库", "说明书")));

        List<KbBriefVO> result = service.listAvailableByIds(ids);

        assertThat(result).hasSize(2);
        assertThat(capturedIds()).containsExactly(300L, 301L);
    }

    @Test
    @DisplayName("重复 id 去重，保留首次出现的位置")
    void duplicatesRemovedKeepingFirstPosition() {
        when(knowledgeBaseService.listActiveByIds(anyList()))
                .thenReturn(List.of(kb(300L, "规章制度库", "员工手册"), kb(301L, "产品资料库", "说明书")));

        List<KbBriefVO> result = service.listAvailableByIds(List.of(300L, 301L, 300L, 301L, 300L));

        assertThat(result).extracting(KbBriefVO::id).containsExactly(300L, 301L);
        assertThat(capturedIds()).containsExactly(300L, 301L);
    }

    @Test
    @DisplayName("不可用的 id 静默跳过，不出现在结果里")
    void unavailableIdsSkippedSilently() {
        when(knowledgeBaseService.listActiveByIds(anyList()))
                .thenReturn(List.of(kb(300L, "规章制度库", "员工手册")));

        List<KbBriefVO> result = service.listAvailableByIds(List.of(300L, 999L));

        assertThat(result).extracting(KbBriefVO::id).containsExactly(300L);
    }

    @Test
    @DisplayName("返回顺序与入参一致")
    void orderFollowsInput() {
        when(knowledgeBaseService.listActiveByIds(anyList())).thenReturn(List.of(
                kb(300L, "规章制度库", "员工手册"),
                kb(301L, "产品资料库", "说明书"),
                kb(302L, "客服问答库", "常见问题")));

        List<KbBriefVO> result = service.listAvailableByIds(List.of(300L, 301L, 302L));

        assertThat(result).extracting(KbBriefVO::id).containsExactly(300L, 301L, 302L);
    }

    @Test
    @DisplayName("字段映射：id / name / description 原样带出")
    void fieldMapping() {
        when(knowledgeBaseService.listActiveByIds(anyList()))
                .thenReturn(List.of(kb(300L, "规章制度库", "员工手册、考勤、请假、报销制度")));

        KbBriefVO brief = service.listAvailableByIds(List.of(300L)).get(0);

        assertThat(brief.id()).isEqualTo(300L);
        assertThat(brief.name()).isEqualTo("规章制度库");
        assertThat(brief.description()).isEqualTo("员工手册、考勤、请假、报销制度");
    }
}
