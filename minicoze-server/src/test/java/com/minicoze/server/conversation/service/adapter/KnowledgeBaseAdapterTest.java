package com.minicoze.server.conversation.service.adapter;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.common.exception.agent.KnowledgeBaseMeta;
import com.minicoze.server.knowledge.service.KnowledgeBaseQueryService;
import com.minicoze.server.knowledge.vo.KbBriefVO;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link KnowledgeBaseAdapter} 单测。
 *
 * 覆盖「核心 B 契约 → 本模块 {@link KnowledgeBaseMeta}」的映射，
 * 以及跨模块边界的防御性处理。
 */
class KnowledgeBaseAdapterTest {

    /** 桩：记录被调用时的入参，便于断言「空入参不会透传到核心 B」 */
    private static class QueryStub implements KnowledgeBaseQueryService {
        List<Long> lastKbIds;
        List<KbBriefVO> answer = List.of();
        RuntimeException toThrow;

        @Override
        public List<KbBriefVO> listAvailableByIds(List<Long> kbIds) {
            this.lastKbIds = kbIds;
            if (toThrow != null) {
                throw toThrow;
            }
            return answer;
        }
    }

    private static KnowledgeBaseAdapter adapterWith(KnowledgeBaseQueryService svc) {
        return new KnowledgeBaseAdapter(svc);
    }

    @Test
    @DisplayName("正常映射：id/name/description 逐字透传")
    void mapsFields() {
        QueryStub stub = new QueryStub();
        stub.answer = List.of(new KbBriefVO(1001L, "规章制度库", "员工手册、考勤、请假制度"));

        List<KnowledgeBaseMeta> bases = adapterWith(stub).listBases(List.of(1001L));

        assertEquals(1, bases.size());
        KnowledgeBaseMeta meta = bases.get(0);
        assertEquals(1001L, meta.id());
        assertEquals("规章制度库", meta.name());
        assertEquals("员工手册、考勤、请假制度", meta.description());
    }

    @Test
    @DisplayName("🔴 空/ null 入参直接短路，绝不透传给核心 B（防查全量）")
    void emptyIdsShortCircuit() {
        QueryStub stub = new QueryStub();
        KnowledgeBaseAdapter adapter = adapterWith(stub);

        assertTrue(adapter.listBases(null).isEmpty());
        assertTrue(adapter.listBases(List.of()).isEmpty());

        // 关键：一次都不能调到核心 B，否则「没绑知识库」会被解释成「查全部」
        assertEquals(null, stub.lastKbIds, "空入参不应透传到核心 B");
    }

    @Test
    @DisplayName("顺序保持：核心 B 保证的顺序原样下发，不重排")
    void preservesOrder() {
        QueryStub stub = new QueryStub();
        stub.answer = List.of(
                new KbBriefVO(30L, "C库", "c"),
                new KbBriefVO(10L, "A库", "a"),
                new KbBriefVO(20L, "B库", "b"));

        List<KnowledgeBaseMeta> bases = adapterWith(stub).listBases(List.of(30L, 10L, 20L));

        // 重排会让 extra.kbIds 与工具描述里的库顺序不一致，模型看到的和实际检索的对不上
        assertEquals(List.of(30L, 10L, 20L), bases.stream().map(KnowledgeBaseMeta::id).toList());
    }

    @Test
    @DisplayName("绑了但查不到（已删/停用）：返回空列表，不报错")
    void noAvailableReturnsEmpty() {
        QueryStub stub = new QueryStub();
        stub.answer = List.of();

        assertTrue(adapterWith(stub).listBases(List.of(9999L)).isEmpty());
    }

    @Test
    @DisplayName("核心 B 返回 null：按空处理，不 NPE")
    void nullAnswerIsSafe() {
        QueryStub stub = new QueryStub();
        stub.answer = null;

        assertTrue(adapterWith(stub).listBases(List.of(1L)).isEmpty());
    }

    @Test
    @DisplayName("name/description 为 null：降级成空串（Python 侧直接拼字符串）")
    void nullFieldsBecomeEmptyString() {
        QueryStub stub = new QueryStub();
        stub.answer = List.of(new KbBriefVO(1L, null, null));

        KnowledgeBaseMeta meta = adapterWith(stub).listBases(List.of(1L)).get(0);
        assertEquals("", meta.name());
        assertEquals("", meta.description());
    }

    @Test
    @DisplayName("缺 id 的脏数据：跳过而不是产出 id=null 的条目")
    void missingIdIsSkipped() {
        QueryStub stub = new QueryStub();
        stub.answer = List.of(
                new KbBriefVO(null, "脏数据", "无 id"),
                new KbBriefVO(2L, "正常库", "正常"));

        List<KnowledgeBaseMeta> bases = adapterWith(stub).listBases(List.of(2L));
        assertEquals(1, bases.size());
        assertEquals(2L, bases.get(0).id());
    }

    @Test
    @DisplayName("核心 B 抛业务异常：原样上抛，不吞成空列表")
    void businessExceptionPropagates() {
        QueryStub stub = new QueryStub();
        BusinessException tooMany =
                new BusinessException(ErrorCode.PARAM_INVALID, "kbIds 最多 50 个");
        stub.toThrow = tooMany;

        BusinessException thrown = assertThrows(BusinessException.class,
                () -> adapterWith(stub).listBases(List.of(1L)));

        // 🔴 必须同一个实例：吞掉再 new 一个会丢失原始堆栈与错误码语义
        assertSame(tooMany, thrown);
    }
}