package com.minicoze.server.knowledge.service.impl;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.assertj.core.data.Offset;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 混合融合的分数计算。
 *
 * 守的是「α=0 与现网等价」与「融合分可读」：
 * 融合分是对外的可见字段，做 min-max 归一化会让单候选/同分场景的融合分变成 0，
 * 用户看到的是「融合分 0」却不知道自己命中了什么。
 */
@DisplayName("混合融合")
class ScoreFusionTest {

    private final ScoreFusion fusion = new ScoreFusion();

    @Test
    @DisplayName("α=0 时融合分等于向量分（与现网等价）")
    void alphaZeroKeepsVectorScore() {
        Map<Long, Double> vector = Map.of(1L, 0.8D, 2L, 0.6D);

        Map<Long, Double> fused = fusion.fuse(vector, Map.of(), 0.0D);

        assertThat(fused.get(1L)).isEqualTo(0.8D);
        assertThat(fused.get(2L)).isEqualTo(0.6D);
    }

    @Test
    @DisplayName("α=1 时融合分等于词法分")
    void alphaOneUsesLexicalOnly() {
        Map<Long, Double> vector = Map.of(1L, 0.8D);
        Map<Long, Double> lexical = Map.of(1L, 0.4D, 2L, 0.9D);

        Map<Long, Double> fused = fusion.fuse(vector, lexical, 1.0D);

        assertThat(fused.get(1L)).isCloseTo(0.4D, Offset.offset(1e-9));
        assertThat(fused.get(2L)).isCloseTo(0.9D, Offset.offset(1e-9));
    }

    @Test
    @DisplayName("融合是加权和：α·词法 + (1-α)·向量")
    void fusesWeighted() {
        Map<Long, Double> vector = Map.of(1L, 0.8D);
        Map<Long, Double> lexical = Map.of(1L, 0.4D);

        Map<Long, Double> fused = fusion.fuse(vector, lexical, 0.25D);

        assertThat(fused.get(1L)).isCloseTo(0.25D * 0.4D + 0.75D * 0.8D, Offset.offset(1e-9));
    }

    @Test
    @DisplayName("词法分高的切片融合后应排在前面（混合检索的意义）")
    void lexicalMatchWins() {
        Map<Long, Double> vector = Map.of(1L, 0.90D, 2L, 0.80D);
        Map<Long, Double> lexical = Map.of(1L, 0.0D, 2L, 1.0D);

        Map<Long, Double> fused = fusion.fuse(vector, lexical, 0.5D);

        assertThat(fused.get(2L)).isGreaterThan(fused.get(1L));
    }

    @Test
    @DisplayName("单候选时融合分仍是可读值（不做 min-max 归一化）")
    void singleCandidateKeepsReadableScore() {
        Map<Long, Double> vector = Map.of(1L, 0.8D);
        Map<Long, Double> lexical = Map.of(1L, 0.4D);

        Map<Long, Double> fused = fusion.fuse(vector, lexical, 0.5D);

        assertThat(fused.get(1L)).isCloseTo(0.5D * 0.4D + 0.5D * 0.8D, Offset.offset(1e-9));
        assertThat(fused.get(1L)).isGreaterThan(0.0D);
    }

    @Test
    @DisplayName("只在词法路出现的 chunk：向量分按 0 计")
    void lexicalOnlyCandidateCountsZeroVector() {
        Map<Long, Double> vector = Map.of(1L, 0.8D);
        Map<Long, Double> lexical = Map.of(2L, 0.6D);

        Map<Long, Double> fused = fusion.fuse(vector, lexical, 0.5D);

        assertThat(fused.get(2L)).isCloseTo(0.5D * 0.6D, Offset.offset(1e-9));
    }
}
