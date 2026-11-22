package com.minicoze.server.knowledge.service.impl;

import static org.assertj.core.api.Assertions.assertThat;

import com.minicoze.server.knowledge.vo.HitVO;
import java.util.List;
import java.util.Map;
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
        // 单空间不走 RRF：rrfScore 恒 null
        assertThat(merged).allSatisfy(h -> assertThat(h.hit().rrfScore()).isNull());
    }

    @Test
    @DisplayName("跨向量空间：按名次融合（RRF），同名次时余弦分高的在前")
    void crossSpaceUsesRankFusion() {
        List<HitMerger.ScoredHit> modelA = List.of(hit(11L, 0.95D), hit(12L, 0.80D));
        List<HitMerger.ScoredHit> modelB = List.of(hit(21L, 0.30D));

        List<HitMerger.ScoredHit> merged = HitMerger.merge(List.of(modelA, modelB), 3);

        // a1 与 b1 同为第 1 名 → 按余弦分兜底，a1 在前；b1 的名次优于 a2 → b1 在 a2 之前
        assertThat(merged).extracting(h -> h.hit().chunkId()).containsExactly("11", "21", "12");
        // 跨空间走 RRF：rrfScore 回填且随名次降序（双路命中的 a2 只有一路名次）
        assertThat(merged.get(0).hit().rrfScore())
                .isGreaterThanOrEqualTo(merged.get(1).hit().rrfScore());
        assertThat(merged.get(1).hit().rrfScore())
                .isGreaterThanOrEqualTo(merged.get(2).hit().rrfScore());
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

    /** 指定文档/库的命中项（限额用例用） */
    private HitMerger.ScoredHit hit(long chunkId, String docId, String kbId, double score) {
        HitVO hit = new HitVO(String.valueOf(chunkId), "content-" + chunkId, docId,
                "doc.docx", kbId, "kb", null, null, score);
        return new HitMerger.ScoredHit(hit, chunkId);
    }

    @Test
    @DisplayName("限额生效：同一文档保留前 N 条（降序天然取最高分），其余名额给其它文档")
    void perDocLimitKeepsHighestScorePerDoc() {
        // doc1 有 5 条高分，doc2/doc3 各 1 条；limit=2 时 doc1 只留 2 条，名额让给 doc2/doc3
        List<HitMerger.ScoredHit> space = List.of(
                hit(1L, "d1", "kb-1", 0.95D),
                hit(2L, "d1", "kb-1", 0.90D),
                hit(3L, "d1", "kb-1", 0.85D),
                hit(4L, "d1", "kb-1", 0.80D),
                hit(5L, "d1", "kb-1", 0.75D),
                hit(6L, "d2", "kb-1", 0.70D),
                hit(7L, "d3", "kb-1", 0.65D));

        List<HitMerger.ScoredHit> merged =
                HitMerger.merge(List.of(space), 5, Map.of("kb-1", 2));

        assertThat(merged).extracting(h -> h.hit().chunkId())
                .containsExactly("1", "2", "6", "7");
    }

    @Test
    @DisplayName("限额 0（显式关）与空 Map：行为与旧版逐条一致（回滚开关口径）")
    void zeroLimitIsNoOp() {
        List<HitMerger.ScoredHit> space = List.of(
                hit(1L, "d1", "kb-1", 0.95D),
                hit(2L, "d1", "kb-1", 0.90D),
                hit(3L, "d1", "kb-1", 0.85D),
                hit(4L, "d1", "kb-1", 0.80D));

        // 显式 0
        List<HitMerger.ScoredHit> zeroed =
                HitMerger.merge(List.of(space), 5, Map.of("kb-1", 0));
        assertThat(zeroed).extracting(h -> h.hit().chunkId())
                .containsExactly("1", "2", "3", "4");

        // 空 Map（全库都不限额）
        List<HitMerger.ScoredHit> empty = HitMerger.merge(List.of(space), 5, Map.of());
        assertThat(empty).extracting(h -> h.hit().chunkId())
                .containsExactly("1", "2", "3", "4");

        // 旧签名（不带限额）= 同上
        List<HitMerger.ScoredHit> legacy = HitMerger.merge(List.of(space), 5);
        assertThat(legacy).extracting(h -> h.hit().chunkId())
                .containsExactly("1", "2", "3", "4");
    }

    @Test
    @DisplayName("限额 > topK 时不生效（topK=2 / limit=5）")
    void limitAboveTopKIsNoOp() {
        List<HitMerger.ScoredHit> space = List.of(
                hit(1L, "d1", "kb-1", 0.95D),
                hit(2L, "d1", "kb-1", 0.90D),
                hit(3L, "d1", "kb-1", 0.85D));

        List<HitMerger.ScoredHit> merged =
                HitMerger.merge(List.of(space), 2, Map.of("kb-1", 5));

        assertThat(merged).extracting(h -> h.hit().chunkId()).containsExactly("1", "2");
    }

    @Test
    @DisplayName("限额 1 时 topK 多样性拉满（topK=10 / limit=1）")
    void limitOneForcesDocDiversity() {
        List<HitMerger.ScoredHit> space = List.of(
                hit(1L, "d1", "kb-1", 0.95D),
                hit(2L, "d1", "kb-1", 0.90D),
                hit(3L, "d1", "kb-1", 0.85D),
                hit(4L, "d2", "kb-1", 0.80D),
                hit(5L, "d3", "kb-1", 0.75D));

        List<HitMerger.ScoredHit> merged =
                HitMerger.merge(List.of(space), 10, Map.of("kb-1", 1));

        // 每个文档最多 1 条 → 只剩 d1 第一条 + d2 + d3
        assertThat(merged).extracting(h -> h.hit().chunkId())
                .containsExactly("1", "4", "5");
    }

    @Test
    @DisplayName("跨向量空间：限额按 kbId+docId 累计，RRF 融合后同样生效")
    void perDocLimitAppliesAcrossSpaces() {
        // 两个空间来自同一 kb-1（同库不同模型），d1 在两路都命中前 2 名
        List<HitMerger.ScoredHit> spaceA = List.of(
                hit(1L, "d1", "kb-1", 0.95D),
                hit(2L, "d1", "kb-1", 0.90D),
                hit(3L, "d2", "kb-1", 0.60D));
        List<HitMerger.ScoredHit> spaceB = List.of(
                hit(11L, "d1", "kb-1", 0.92D),
                hit(12L, "d1", "kb-1", 0.88D),
                hit(13L, "d3", "kb-1", 0.55D));

        List<HitMerger.ScoredHit> merged =
                HitMerger.merge(List.of(spaceA, spaceB), 4, Map.of("kb-1", 1));

        // RRF 排序：[1, 11, 2, 12, 3, 13]（d1 双路名次 1+2 压过 d2/d3 的名次 3）
        // 限额 1 → d1 只留 chunkId=1，11/2/12 被丢弃，d2(3)/d3(13) 补位；
        // 6 条候选限额后只剩 3 条，topK=4 不再约束数量
        assertThat(merged).extracting(h -> h.hit().chunkId())
                .containsExactly("1", "3", "13");
    }
}
