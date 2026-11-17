package com.minicoze.server.knowledge.chunk;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 切片配置的档位约束。
 *
 * 🔴 收紧参数不是刁难：让「传了没生效」变成显式报错，比让它悄悄被忽略好。
 * 这组测试钉的就是「改了档位规则必须同步改这里」，免得后端默默吞掉用户参数。
 */
@DisplayName("切片配置")
class ChunkConfigTest {

    @Test
    @DisplayName("default 档：500/50/字符窗")
    void defaultStrategy() {
        ChunkConfig config = ChunkConfig.resolve("default", null, null, null);

        assertThat(config.strategy()).isEqualTo("default");
        assertThat(config.chunkSize()).isEqualTo(500);
        assertThat(config.overlap()).isEqualTo(50);
        assertThat(config.boundary()).isEqualTo(ChunkBoundary.CHAR);
    }

    @Test
    @DisplayName("markdown 档：500/50/句子边界")
    void markdownStrategy() {
        ChunkConfig config = ChunkConfig.resolve("markdown", null, null, null);

        assertThat(config.strategy()).isEqualTo("markdown");
        assertThat(config.chunkSize()).isEqualTo(500);
        assertThat(config.overlap()).isEqualTo(50);
        assertThat(config.boundary()).isEqualTo(ChunkBoundary.SENTENCE);
    }

    @Test
    @DisplayName("custom 档：大小、重叠、边界都可配")
    void customStrategy() {
        ChunkConfig config = ChunkConfig.resolve("custom", 800, 100, "paragraph");

        assertThat(config.strategy()).isEqualTo("custom");
        assertThat(config.chunkSize()).isEqualTo(800);
        assertThat(config.overlap()).isEqualTo(100);
        assertThat(config.boundary()).isEqualTo(ChunkBoundary.PARAGRAPH);
    }

    @Test
    @DisplayName("default 档传了非 500 的 chunkSize → 40000（不是悄悄忽略）")
    void defaultStrategyRejectsCustomSize() {
        assertThatThrownBy(() -> ChunkConfig.resolve("default", 800, null, null))
                .isInstanceOf(BusinessException.class)
                .satisfies(e -> assertThat(((BusinessException) e).getCode())
                        .isEqualTo(ErrorCode.PARAM_INVALID.getCode()));
    }

    @Test
    @DisplayName("markdown 档传了非 50 的 overlap → 40000")
    void markdownStrategyRejectsCustomOverlap() {
        assertThatThrownBy(() -> ChunkConfig.resolve("markdown", null, 100, null))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("default/markdown 档不能单独指定边界 → 40000")
    void fixedStrategyRejectsBoundary() {
        assertThatThrownBy(() -> ChunkConfig.resolve("default", null, null, "sentence"))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> ChunkConfig.resolve("markdown", null, null, "paragraph"))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("不认识的策略 → 40000")
    void unknownStrategyRejected() {
        assertThatThrownBy(() -> ChunkConfig.resolve("semantic", null, null, null))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("custom 档的 chunkSize 越界 → 40000")
    void customSizeOutOfRange() {
        assertThatThrownBy(() -> ChunkConfig.resolve("custom", 50, 10, null))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> ChunkConfig.resolve("custom", 5000, 10, null))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("custom 档的 overlap 超过 chunkSize/2 → 40000")
    void customOverlapTooLarge() {
        assertThatThrownBy(() -> ChunkConfig.resolve("custom", 100, 60, null))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("不认识的边界 → 40000")
    void unknownBoundaryRejected() {
        assertThatThrownBy(() -> ChunkConfig.resolve("custom", 500, 50, "token"))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("落库形态与读回互逆")
    void mapRoundTrip() {
        ChunkConfig config = ChunkConfig.resolve("custom", 800, 100, "paragraph");

        Map<String, Object> map = config.toMap();
        assertThat(map).containsEntry("strategy", "custom")
                .containsEntry("chunkSize", 800)
                .containsEntry("overlap", 100)
                .containsEntry("boundary", "paragraph");
        assertThat(ChunkConfig.fromMap(map)).isEqualTo(config);
    }

    @Test
    @DisplayName("读库遇到脏数据回退到默认档，不炸")
    void fromMapIsLenient() {
        assertThat(ChunkConfig.fromMap(null)).isNull();
        assertThat(ChunkConfig.fromMap(Map.of())).isNull();

        Map<String, Object> garbage = new LinkedHashMap<>();
        garbage.put("strategy", "不存在的档位");
        garbage.put("chunkSize", "不是数字");
        assertThat(ChunkConfig.fromMap(garbage)).isEqualTo(ChunkConfig.defaults());
    }

    @Test
    @DisplayName("读库遇到缺字段的旧行也能补齐默认值")
    void fromMapFillsDefaults() {
        Map<String, Object> legacy = new LinkedHashMap<>();
        legacy.put("strategy", "default");
        legacy.put("chunkSize", 500);
        legacy.put("overlap", 50);

        ChunkConfig config = ChunkConfig.fromMap(legacy);

        assertThat(config).isNotNull();
        assertThat(config.strategy()).isEqualTo("default");
        assertThat(config.boundary()).isEqualTo(ChunkBoundary.CHAR);
    }

    @Test
    @DisplayName("读库：markdown 快照带着 boundary 字段也不能退化成默认档")
    void fromMapKeepsMarkdownSnapshot() {
        // 落库形态四个字段齐全。markdown 档的快照里 boundary=sentence，
        // 若按「请求校验」去解析，会被当成非法组合静默回退到 default ——
        // 后果是「快照写着 markdown，实际按 default 重新切」
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("strategy", "markdown");
        snapshot.put("chunkSize", 500);
        snapshot.put("overlap", 50);
        snapshot.put("boundary", "sentence");

        ChunkConfig config = ChunkConfig.fromMap(snapshot);

        assertThat(config).isNotNull();
        assertThat(config.strategy()).isEqualTo("markdown");
        assertThat(config.chunkSize()).isEqualTo(500);
        assertThat(config.overlap()).isEqualTo(50);
        assertThat(config.boundary()).isEqualTo(ChunkBoundary.SENTENCE);
    }

    @Test
    @DisplayName("读库：default 档快照也是 default，不因带了 boundary 变样")
    void fromMapKeepsDefaultSnapshot() {
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("strategy", "default");
        snapshot.put("chunkSize", 500);
        snapshot.put("overlap", 50);
        snapshot.put("boundary", "char");

        ChunkConfig config = ChunkConfig.fromMap(snapshot);

        assertThat(config).isEqualTo(ChunkConfig.defaults());
    }
}
