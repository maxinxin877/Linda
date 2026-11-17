package com.minicoze.server.knowledge.chunk;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 切片配置的优先级链。
 *
 * 🔴 最要紧的一条：reparse 时文档快照排在库级默认前面。
 * 排错了的后果是「改了库级默认 → 所有历史文档的切法被静默换掉」，
 * 而这些文档的切片可能被人手工编辑过 —— 没有任何提示就变了。
 */
@DisplayName("切片配置优先级")
class ChunkConfigResolverTest {

    private final ChunkConfigResolver resolver = new ChunkConfigResolver();

    private Map<String, Object> config(String strategy, int size, int overlap, String boundary) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("strategy", strategy);
        map.put("chunkSize", size);
        map.put("overlap", overlap);
        map.put("boundary", boundary);
        return map;
    }

    @Test
    @DisplayName("登记：请求配置优先于库级默认")
    void registerRequestWinsOverKb() {
        ChunkConfig requested = ChunkConfig.resolve("custom", 800, 100, "paragraph");

        ChunkConfig resolved = resolver.resolveForRegister(requested,
                config("custom", 400, 40, "sentence"));

        assertThat(resolved.chunkSize()).isEqualTo(800);
        assertThat(resolved.boundary()).isEqualTo(ChunkBoundary.PARAGRAPH);
    }

    @Test
    @DisplayName("登记：没有请求配置时用库级默认")
    void registerFallsBackToKb() {
        ChunkConfig resolved = resolver.resolveForRegister(null,
                config("custom", 400, 40, "sentence"));

        assertThat(resolved.strategy()).isEqualTo("custom");
        assertThat(resolved.chunkSize()).isEqualTo(400);
    }

    @Test
    @DisplayName("登记：既没有请求也没有库级默认 → 全局默认档")
    void registerFallsBackToGlobalDefault() {
        ChunkConfig resolved = resolver.resolveForRegister(null, null);

        assertThat(resolved).isEqualTo(ChunkConfig.defaults());
    }

    @Test
    @DisplayName("reparse：请求配置优先于文档快照")
    void reparseRequestWinsOverSnapshot() {
        ChunkConfig requested = ChunkConfig.resolve("custom", 800, 100, "paragraph");

        ChunkConfig resolved = resolver.resolveForReparse(requested,
                config("custom", 400, 40, "sentence"),
                config("custom", 200, 20, "char"));

        assertThat(resolved.chunkSize()).isEqualTo(800);
    }

    @Test
    @DisplayName("reparse：没传配置时沿用文档快照，不吃库级默认")
    void reparseKeepsSnapshotOverKbDefault() {
        ChunkConfig resolved = resolver.resolveForReparse(null,
                config("custom", 400, 40, "sentence"),
                config("custom", 200, 20, "char"));

        assertThat(resolved.chunkSize()).isEqualTo(400);
        assertThat(resolved.boundary()).isEqualTo(ChunkBoundary.SENTENCE);
    }

    @Test
    @DisplayName("reparse：老文档没有快照时才吃库级默认")
    void reparseFallsBackToKbWhenNoSnapshot() {
        ChunkConfig resolved = resolver.resolveForReparse(null, null,
                config("custom", 200, 20, "char"));

        assertThat(resolved.chunkSize()).isEqualTo(200);
    }

    @Test
    @DisplayName("reparse：既没快照也没库级默认 → 全局默认档")
    void reparseFallsBackToGlobalDefault() {
        ChunkConfig resolved = resolver.resolveForReparse(null, null, null);

        assertThat(resolved).isEqualTo(ChunkConfig.defaults());
    }
}
