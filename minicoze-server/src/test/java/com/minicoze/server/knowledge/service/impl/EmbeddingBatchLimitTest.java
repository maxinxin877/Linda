package com.minicoze.server.knowledge.service.impl;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 批大小闸门的口径。
 *
 * 这些断言锁的是「配置只能把批次调小、不能调大」这条规则本身。
 * 单测层面先钉住规则，{@code DirectEmbedder} 的行为用例再钉住规则在真实 HTTP 上的效果，
 * 两层都要有：只有后者时，规则被改坏要等到打真实上游才暴露。
 */
@DisplayName("Embedding 批大小闸门")
class EmbeddingBatchLimitTest {

    @Test
    @DisplayName("配置值大于服务商上限时按上限截断（不能突破 10 条）")
    void clampsToProviderLimit() {
        assertThat(EmbeddingBatchLimit.effectiveBatchSize(32)).isEqualTo(10);
        assertThat(EmbeddingBatchLimit.effectiveBatchSize(64)).isEqualTo(10);
        assertThat(EmbeddingBatchLimit.effectiveBatchSize(Integer.MAX_VALUE)).isEqualTo(10);
    }

    @Test
    @DisplayName("配置值小于上限时按配置走（允许运营侧主动调小）")
    void keepsSmallerConfiguredValue() {
        assertThat(EmbeddingBatchLimit.effectiveBatchSize(1)).isEqualTo(1);
        assertThat(EmbeddingBatchLimit.effectiveBatchSize(2)).isEqualTo(2);
        assertThat(EmbeddingBatchLimit.effectiveBatchSize(10)).isEqualTo(10);
    }

    @Test
    @DisplayName("配置值缺失或为负 → 按上限走，绝不退回 0（否则会死循环）")
    void nonPositiveFallsBackToLimit() {
        assertThat(EmbeddingBatchLimit.effectiveBatchSize(0)).isEqualTo(10);
        assertThat(EmbeddingBatchLimit.effectiveBatchSize(-1)).isEqualTo(10);
        assertThat(EmbeddingBatchLimit.effectiveBatchSize(Integer.MIN_VALUE)).isEqualTo(10);
    }

    @Test
    @DisplayName("闸门常量就是 10：DashScope 百炼的单次 input 条数上限")
    void limitMatchesProviderContract() {
        assertThat(EmbeddingBatchLimit.MAX_INPUTS_PER_REQUEST).isEqualTo(10);
    }
}
