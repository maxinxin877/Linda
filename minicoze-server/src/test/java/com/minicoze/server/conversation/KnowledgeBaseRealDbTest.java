package com.minicoze.server.conversation;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;

import com.minicoze.server.common.exception.agent.KnowledgeBaseMeta;
import com.minicoze.server.conversation.service.adapter.KnowledgeBaseAdapter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 知识库接入的真实库联调验证（需 pgvector + 已跑完迁移）。
 *
 * 与 {@code KnowledgeBaseAdapterTest} 的分工：那边用桩验证映射逻辑，本类用
 * 真库 + 真 Service 验证「核心 B 的 SQL 过滤语义」是否与我的适配器假设一致
 * ——尤其是 ACTIVE/DISABLED 过滤与顺序保持，那是桩测不出来的。
 *
 * 运行需设置：{@code RUN_PG_INTEGRATION_TEST=true}（默认跳过，避免 CI 无库时红）。
 * 数据由 {@code docs/19} 的联调脚本预置（kbId 900001 ACTIVE / 900003 DISABLED）。
 */
@SpringBootTest
@TestPropertySource(properties = {
        "minicoze.dev.llm.enabled=false",
        "minicoze.model.api-key.aes-key=MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY="
})
@org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(
        named = "RUN_PG_INTEGRATION_TEST", matches = "true")
class KnowledgeBaseRealDbTest {

    /** 预置数据：ACTIVE */
    private static final long KB_ACTIVE = 900001L;
    /** 预置数据：DISABLED（必须被过滤掉） */
    private static final long KB_DISABLED = 900003L;
    /** 不存在的 id */
    private static final long KB_MISSING = 888888L;

    @Autowired
    private KnowledgeBaseAdapter adapter;

    @Test
    @DisplayName("🔴 真实库：DISABLED 库必须被过滤，只返回 ACTIVE")
    void disabledIsFiltered() {
        List<KnowledgeBaseMeta> bases = adapter.listBases(List.of(KB_ACTIVE, KB_DISABLED, KB_MISSING));

        assertEquals(1, bases.size(), "3 个 id 里只有 1 个 ACTIVE，实际=" + bases);
        assertEquals(KB_ACTIVE, bases.get(0).id());
        assertEquals("公司规章制度库", bases.get(0).name());
    }

    @Test
    @DisplayName("真实库：name/description 从 DB 正确读出")
    void fieldsComeFromDb() {
        KnowledgeBaseMeta meta = adapter.listBases(List.of(KB_ACTIVE)).get(0);

        // 这两个字段会写进给模型的工具描述，读错了模型就查错库
        assertTrue(meta.name().contains("规章制度"), "name 应来自 DB，实际=" + meta.name());
        assertFalse(meta.description().isBlank(), "description 不应为空，否则模型只能靠名字猜");
    }

    @Test
    @DisplayName("真实库：空入参不查库（防全表）")
    void emptyShortCircuits() {
        assertTrue(adapter.listBases(List.of()).isEmpty());
        assertTrue(adapter.listBases(null).isEmpty());
    }

    @Test
    @DisplayName("真实库：全部不可用时返回空，不抛异常")
    void allUnavailableReturnsEmpty() {
        assertTrue(adapter.listBases(List.of(KB_DISABLED, KB_MISSING)).isEmpty());
    }

    @Test
    @DisplayName("真实库：顺序与入参一致（KB 保证，我的适配器不重排）")
    void orderFollowsInput() {
        List<Long> input = List.of(KB_ACTIVE, 900002L, KB_ACTIVE);
        List<KnowledgeBaseMeta> bases = adapter.listBases(input);

        // 重复 id 去重；ACTIVE 的按入参首次出现顺序
        assertTrue(bases.size() >= 1);
        assertEquals(KB_ACTIVE, bases.get(0).id(), "第一个应是最先出现的 ACTIVE 库");
    }
}