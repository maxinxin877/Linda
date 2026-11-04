package com.minicoze.server.knowledge.service.impl;

import static org.assertj.core.api.Assertions.assertThat;

import com.minicoze.server.knowledge.vo.EmbeddingProbeVO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 2.17 探活语义：不可达时仍 HTTP 200 + code=0，只靠 {@code reachable=false} 表达；
 * 前端据此提示「模型服务未就绪」。
 *
 * <p>{@code reachable} 由 record 自行推导，调用方传什么都算不出矛盾结果。
 */
@DisplayName("Embedding 探活语义：reachable = list && embed && count>0")
class EmbeddingProbeVOTest {

    @Test
    @DisplayName("全部可达且有可用配置 → reachable=true")
    void allReachable_reachable() {
        assertThat(new EmbeddingProbeVO(true, true, 1).reachable()).isTrue();
    }

    @Test
    @DisplayName("列表可达但无可用配置 → reachable=false")
    void emptyConfigs_notReachable() {
        assertThat(new EmbeddingProbeVO(true, false, 0).reachable()).isFalse();
    }

    @Test
    @DisplayName("任一接口不可达 → reachable=false")
    void anyUnreachable_notReachable() {
        assertThat(new EmbeddingProbeVO(false, true, 1).reachable()).isFalse();
        assertThat(new EmbeddingProbeVO(true, false, 1).reachable()).isFalse();
        assertThat(new EmbeddingProbeVO(false, false, 0).reachable()).isFalse();
    }
}
