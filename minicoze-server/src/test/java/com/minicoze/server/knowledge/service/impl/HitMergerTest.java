package com.minicoze.server.knowledge.service.impl;

import static org.assertj.core.api.Assertions.assertThat;

import com.minicoze.server.knowledge.vo.HitVO;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 检索结果合并。
 *
 * <p>🔴 跨 Embedding 模型的原始余弦分不可比：直接混排会出现「A 模型 0.3 分压过
 * B 模型 0.9 分」。同一向量空间内仍然按余弦分排序，只有跨空间才用 RRF 按名次融合。
 */
@DisplayName("检索结果合并")
class HitMergerTest {

    @Test
    @DisplayName("同一向量空间：保持余弦分降序")
    void singleSpaceKeepsScoreOrder() {
        List<HitMerger.ScoredHit> space = List.of(hit(1L, 0.95D), hit(2L, 0.80D), hit(3L, 0.40D));

        List<HitMerger.ScoredHit> merged = HitMerger.merge(List.of(space), 2);

        assertThat(merged).extracting(h -> h.hit().chunkId()).containsExactly("1", "2");
    }

    @Test
    @DisplayName("跨向量空间：按名次融合（RRF），同名次时余弦分高的在前")
    void crossSpaceUsesRankFusion() {
        List<HitMerger.ScoredHit> modelA = List.of(hit(11L, 0.95D), hit(12L, 0.80D));
        List<HitMerger.ScoredHit> modelB = List.of(hit(21L, 0.30D));

        List<HitMerger.ScoredHit> merged = HitMerger.merge(List.of(modelA, modelB), 3);

        // a1 与 b1 同为第 1 名 → 按余弦分兜底，a1 在前；b1 的名次优于 a2 → b1 在 a2 之前
        assertThat(merged).extracting(h -> h.hit().chunkId()).containsExactly("11", "21", "12");
    }

    @Test
    @DisplayName("单空间时与「按分数排序」完全一致（不引入额外抖动）")
    void singleSpaceIsStable() {
        List<HitMerger.ScoredHit> space = List.of(hit(1L, 0.90D), hit(2L, 0.70D), hit(3L, 0.50D));

        List<HitMerger.ScoredHit> merged = HitMerger.merge(List.of(space), 10);

        assertThat(merged).extracting(h -> h.hit().chunkId()).containsExactly("1", "2", "3");
    }

    private HitMerger.ScoredHit hit(long chunkId, double score) {
        HitVO hit = new HitVO(String.valueOf(chunkId), "content-" + chunkId, "doc-" + chunkId,
                "doc.docx", "kb-1", "kb", null, null, score);
        return new HitMerger.ScoredHit(hit, chunkId);
    }
}
