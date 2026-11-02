package com.minicoze.server.conversation;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import com.minicoze.server.common.exception.AgentRuntimeContext;
import com.minicoze.server.common.exception.agent.AgentInfo;
import com.minicoze.server.conversation.service.adapter.KnowledgeBaseAdapter;
import com.minicoze.server.conversation.service.impl.AgentConfigServiceImpl;
import com.minicoze.server.knowledge.service.KnowledgeBaseQueryService;
import com.minicoze.server.knowledge.vo.KbBriefVO;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 知识库接入装配验证：确认 {@code AgentConfigServiceImpl} 在装了知识库适配器之后，
 * {@code extra.knowledgeEnabled} 能从 false 翻成 true，且 {@code kbIds / kbInfos} 正确下发。
 *
 * 这几条断言是「检索功能接入对话模块」是否真的生效的唯一客观证据——
 * 单测适配器只证明映射对，这里才证明链路通。
 */
class KnowledgeWiringTest {

    /** 本次运行的 Agent id，下发给 Python 当工具流水归属列 */
    private static final Long AGENT_ID = 1001L;

    private static Executor pool() {
        return new ThreadPoolExecutor(2, 2, 0L, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(16), r -> new Thread(r, "kb-wiring"));
    }

    private static <T> ObjectProvider<T> provider(T bean) {
        return new ObjectProvider<>() {
            @Override public T getObject(Object... args) { return bean; }
            @Override public T getIfAvailable() { return bean; }
            @Override public T getIfUnique() { return bean; }
            @Override public T getObject() { return bean; }
        };
    }

    private static <T> ObjectProvider<T> emptyProvider() {
        return new ObjectProvider<>() {
            @Override public T getObject(Object... args) { return null; }
            @Override public T getIfAvailable() { return null; }
            @Override public T getIfUnique() { return null; }
            @Override public T getObject() { return null; }
        };
    }

    private static KnowledgeBaseQueryService kbStub() {
        return kbIds -> kbIds.stream()
                .map(id -> new KbBriefVO(id, "库" + id, "描述" + id))
                .toList();
    }

    /** 只装知识库一路，其余端口留空 —— 隔离验证这一路自己能不能生效 */
    private static AgentConfigServiceImpl withKnowledge() {
        return new AgentConfigServiceImpl(
                emptyProvider(),
                emptyProvider(),
                emptyProvider(),
                emptyProvider(),
                provider(new KnowledgeBaseAdapter(kbStub())),
                pool());
    }

    /** 不装知识库 —— 对照组，模拟「合并前的状态」 */
    private static AgentConfigServiceImpl withoutKnowledge() {
        return new AgentConfigServiceImpl(
                emptyProvider(), emptyProvider(), emptyProvider(),
                emptyProvider(), emptyProvider(), pool());
    }

    private static AgentInfo agentWithKbs(List<Long> kbs) {
        return new AgentInfo(1L, "", 3001L, null, "m", 0.7, null, 8192, 10,
                List.of(), kbs, List.of(), null);
    }

    @Test
    @DisplayName("🔴 接入后：knowledgeEnabled 从 false 翻成 true")
    void knowledgeTurnsOn() {
        AgentRuntimeContext ctx = withKnowledge().buildContext(
                agentWithKbs(List.of(1001L, 1002L)), List.of(), "你好", Map.of(), 1L, 2L, AGENT_ID);

        Map<String, Object> extra = ctx.agentConfig().extra();
        assertEquals(Boolean.TRUE, extra.get("knowledgeEnabled"),
                "装了适配器且绑了库，knowledgeEnabled 必须是 true");
        assertEquals(List.of(1001L, 1002L), extra.get("kbIds"));
    }

    @Test
    @DisplayName("对照组：不装适配器时仍是 false（证明翻转来自适配器而非偶然）")
    void withoutAdapterStaysOff() {
        AgentRuntimeContext ctx = withoutKnowledge().buildContext(
                agentWithKbs(List.of(1001L)), List.of(), "你好", Map.of(), 1L, 2L, AGENT_ID);

        assertFalse((Boolean) ctx.agentConfig().extra().get("knowledgeEnabled"),
                "没装适配器时必须是 false");
    }

    @Test
    @DisplayName("🔴 kbInfos 带出 name+description：Python 靠它生成工具描述")
    void kbInfosCarriesNameAndDescription() {
        AgentRuntimeContext ctx = withKnowledge().buildContext(
                agentWithKbs(List.of(1001L)), List.of(), "你好", Map.of(), 1L, 2L, AGENT_ID);

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> infos =
                (List<Map<String, Object>>) ctx.agentConfig().extra().get("kbInfos");
        assertEquals(1, infos.size());
        assertEquals("库1001", infos.get(0).get("name"));
        assertEquals("描述1001", infos.get(0).get("description"));
    }

    @Test
    @DisplayName("没绑知识库：knowledgeEnabled 为 false，且不产生 kbIds/kbInfos")
    void noBindingKeepsOff() {
        AgentRuntimeContext ctx = withKnowledge().buildContext(
                agentWithKbs(List.of()), List.of(), "你好", Map.of(), 1L, 2L, AGENT_ID);

        Map<String, Object> extra = ctx.agentConfig().extra();
        assertEquals(Boolean.FALSE, extra.get("knowledgeEnabled"));
        // 关键：不能带空 kbIds 数组，Python 侧判据是「kbIds 非空」才算开启
        assertFalse(extra.containsKey("kbIds"));
    }

    @Test
    @DisplayName("绑了但库已删：核心 B 返回空 → 降级为关闭，不报错中断对话")
    void deletedKbDegradesGracefully() {
        KnowledgeBaseQueryService emptyStub = kbIds -> List.of();
        AgentConfigServiceImpl svc = new AgentConfigServiceImpl(
                emptyProvider(), emptyProvider(), emptyProvider(), emptyProvider(),
                provider(new KnowledgeBaseAdapter(emptyStub)), pool());

        AgentRuntimeContext ctx = svc.buildContext(
                agentWithKbs(List.of(9999L)), List.of(), "你好", Map.of(), 1L, 2L, AGENT_ID);

        Map<String, Object> extra = ctx.agentConfig().extra();
        assertFalse((Boolean) extra.get("knowledgeEnabled"), "库不可用时应降级为关闭而不是报错");
    }

    @Test
    @DisplayName("知识库不影响对话本身：模型连接与消息仍正常")
    void doesNotBreakChatFlow() {
        AgentRuntimeContext ctx = withKnowledge().buildContext(
                agentWithKbs(List.of(1001L)), List.of(), "你好", Map.of(), 1L, 2L, AGENT_ID);

        // 最后一条必定是本轮用户输入
        var messages = ctx.messages();
        assertEquals("USER", messages.get(messages.size() - 1).role());
        assertEquals("你好", messages.get(messages.size() - 1).content());
        assertEquals(2L, ctx.userMessageId());
    }
}