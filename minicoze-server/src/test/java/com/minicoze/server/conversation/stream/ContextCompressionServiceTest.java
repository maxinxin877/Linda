package com.minicoze.server.conversation.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.minicoze.server.common.model.AgentRuntimeContext.AgentConfig;

/**
 * 上下文压缩服务测试。
 *
 * 重点不在「压缩结果好不好」（那要真调模型，且主观），
 * 而在**三条边界**：
 *   1. 任何失败都必须降级为 Result.unchanged()，不得抛异常
 *   2. 未达阈值 / 开关关闭 / 已有摘要，都不应触发压缩
 *   3. 引用去重与截断的确定性行为
 *
 * 这些是「压缩功能不会把对话搞挂」的保证。
 */
class ContextCompressionServiceTest {

    private static final String TRACE = "a".repeat(32);

    private ContextCompressionService service(int threshold, int keepRecent, boolean enabled) {
        return new ContextCompressionService(threshold, keepRecent, 8000, enabled);
    }

    /** 一个必然失败的 AgentConfig：baseUrl 指向不存在的地址 */
    private static AgentConfig unreachableConfig() {
        return new AgentConfig(1001L, 1L, 1L, "test-model",
                "http://127.0.0.1:1", "sk-dummy", "", null, null, 8192, null, java.util.Map.of(), null);
    }

    private static AgentConfig blankConfig() {
        return new AgentConfig(1001L, 1L, 1L, null, null, null, "", null, null, 8192, null,
                java.util.Map.of(), null);
    }

    @Test
    @DisplayName("开关关闭：不压缩")
    void disabledDoesNothing() {
        var svc = service(1, 5, false);
        List<String> history = List.of("a".repeat(5000), "b".repeat(5000));

        var result = svc.maybeCompress(history, null, unreachableConfig(), TRACE);

        assertFalse(result.compressed());
    }

    @Test
    @DisplayName("未达阈值：不压缩")
    void underThresholdDoesNothing() {
        var svc = service(100000, 5, true);
        List<String> history = List.of("短消息一", "短消息二");

        var result = svc.maybeCompress(history, null, unreachableConfig(), TRACE);

        assertFalse(result.compressed());
    }

    @Test
    @DisplayName("已有摘要：沿用，不重复压缩")
    void existingSummaryIsReused() {
        var svc = service(1, 2, true);
        List<String> history = List.of("a".repeat(3000), "b".repeat(3000), "c".repeat(3000));

        var result = svc.maybeCompress(history, "已有一份摘要", unreachableConfig(), TRACE);

        assertFalse(result.compressed(), "已有摘要时不应再压，否则摘要会逐版本漂移");
    }

    @Test
    @DisplayName("历史条数不足以裁剪：跳过压缩")
    void tooFewMessagesDoesNothing() {
        // 阈值 1 必然超过，但只有 3 条消息，keepRecent=5 保留不动
        var svc = service(1, 5, true);
        List<String> history = List.of("a".repeat(5000), "b".repeat(5000), "c".repeat(5000));

        var result = svc.maybeCompress(history, null, unreachableConfig(), TRACE);

        assertFalse(result.compressed(), "只有 3 条却要保留 10 条，没有可压的部分");
    }

    @Test
    @DisplayName("模型不可达：降级为未压缩，绝不抛异常")
    void unreachableModelDegradesQuietly() {
        var svc = service(1, 2, true);
        List<String> history = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            history.add("第 " + i + " 条消息".repeat(50));
        }

        // 不抛异常是这条用例的全部意义
        var result = svc.maybeCompress(history, null, unreachableConfig(), TRACE);

        assertFalse(result.compressed(), "压缩失败必须降级，让调用方走原来的截断路径");
        assertNull(result.summary());
    }

    @Test
    @DisplayName("Agent 缺凭据：降级为未压缩，不尝试调用")
    void missingCredentialsDegradesQuietly() {
        var svc = service(1, 2, true);
        List<String> history = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            history.add("第 " + i + " 条消息".repeat(50));
        }

        var result = svc.maybeCompress(history, null, blankConfig(), TRACE);

        assertFalse(result.compressed());
    }

    @Test
    @DisplayName("空历史：不压缩")
    void emptyHistoryDoesNothing() {
        var svc = service(1, 2, true);

        assertFalse(svc.maybeCompress(null, null, unreachableConfig(), TRACE).compressed());
        assertFalse(svc.maybeCompress(List.of(), null, unreachableConfig(), TRACE).compressed());
    }

    // ---------------- 引用去重与截断 ----------------

    @Test
    @DisplayName("同 chunkId 去重，保留分数最高的那条")
    void dedupeKeepsHighestScore() {
        var svc = service(1, 5, true);
        var chunks = List.of(
                new ContextCompressionService.ReferenceChunk("c1", "低分版本", 0.3),
                new ContextCompressionService.ReferenceChunk("c1", "高分版本", 0.9),
                new ContextCompressionService.ReferenceChunk("c2", "另一块", 0.5));

        List<String> kept = svc.dedupeAndTrimReferences(chunks, 100000);

        assertEquals(2, kept.size(), "c1 重复应被去重");
        assertTrue(kept.contains("高分版本"), "必须保留同 id 中分数最高的一条");
        assertFalse(kept.contains("低分版本"));
    }

    @Test
    @DisplayName("按分数降序截断：预算只够一部分时保留高分")
    void trimKeepsHighestScores() {
        var svc = service(1, 5, true);
        var chunks = List.of(
                new ContextCompressionService.ReferenceChunk("low", "低".repeat(100), 0.1),
                new ContextCompressionService.ReferenceChunk("high", "高".repeat(100), 0.9),
                new ContextCompressionService.ReferenceChunk("mid", "中".repeat(100), 0.5));

        // 每个 100 字符 → 约 167 token（含安全系数），预算只够 1 个
        List<String> kept = svc.dedupeAndTrimReferences(chunks, 200);

        assertEquals(1, kept.size());
        assertEquals("高".repeat(100), kept.get(0), "必须保留分数最高的");
    }

    @Test
    @DisplayName("空引用：返回空列表")
    void emptyReferences() {
        var svc = service(1, 5, true);

        assertTrue(svc.dedupeAndTrimReferences(null, 1000).isEmpty());
        assertTrue(svc.dedupeAndTrimReferences(List.of(), 1000).isEmpty());
    }

    @Test
    @DisplayName("id 为 null 时用内容做去重键")
    void nullIdFallsBackToContent() {
        var svc = service(1, 5, true);
        var chunks = List.of(
                new ContextCompressionService.ReferenceChunk(null, "同样内容", 0.3),
                new ContextCompressionService.ReferenceChunk(null, "同样内容", 0.8));

        List<String> kept = svc.dedupeAndTrimReferences(chunks, 100000);

        assertEquals(1, kept.size(), "内容相同应视为同一块");
    }

    @Test
    @DisplayName("Result.unchanged 的字段约定")
    void unchangedShape() {
        var r = ContextCompressionService.Result.unchanged();

        assertFalse(r.compressed());
        assertEquals(-1, r.keepFrom());
        assertNull(r.summary());
        assertNotNull(r);
    }
}
