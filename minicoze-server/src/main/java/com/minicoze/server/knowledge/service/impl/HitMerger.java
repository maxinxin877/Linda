package com.minicoze.server.knowledge.service.impl;

import com.minicoze.server.knowledge.vo.HitVO;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 检索结果合并。
 *
 * <p>🔑 两条规则，对应两类可比性：
 * <ul>
 *   <li><b>同一向量空间</b>（同一 Embedding 模型 + 同一维度）：余弦分可比，直接按分降序；</li>
 *   <li><b>跨向量空间</b>（不同 Embedding 模型）：原始分不可比，用 RRF
 *       （Reciprocal Rank Fusion）按名次融合，避免「A 模型的 0.3 分压过 B 模型的 0.9 分」
 *       这种按原始分混排产生的伪排序。</li>
 * </ul>
 *
 * <p>只有一个向量空间时，合并退化为该空间自身的降序序列，行为与「按余弦分排序」完全一致。
 * 对外返回的 {@code score} 字段始终是余弦相似度，不因融合而改变语义。
 */
final class HitMerger {

    /** RRF 平滑常数（标准取值 60） */
    private static final int RRF_K = 60;

    private HitMerger() {
    }

    /** 带原始 chunkId 的命中项（排序时必须成对移动，trace 记录的是 chunkId） */
    record ScoredHit(HitVO hit, Long chunkId) {
    }

    /**
     * @param spaceLists 每个向量空间一份降序命中列表
     * @param topK 最终返回条数
     */
    static List<ScoredHit> merge(List<List<ScoredHit>> spaceLists, int topK) {
        List<ScoredHit> merged = spaceLists.size() == 1
                ? spaceLists.get(0)
                : fuseByRank(spaceLists);
        List<ScoredHit> hits = new ArrayList<>(Math.min(merged.size(), topK));
        for (ScoredHit item : merged) {
            if (hits.size() >= topK) {
                break;
            }
            hits.add(item);
        }
        return hits;
    }

    /**
     * RRF 融合：score = Σ 1 / (K + rank)，rank 从 1 开始。
     * 同分时按余弦分降序兜底（保证同名次下绝对分高的排前面）。
     */
    private static List<ScoredHit> fuseByRank(List<List<ScoredHit>> spaceLists) {
        Map<Long, Double> rrf = new HashMap<>();
        Map<Long, ScoredHit> items = new LinkedHashMap<>();
        for (List<ScoredHit> space : spaceLists) {
            for (int i = 0; i < space.size(); i++) {
                ScoredHit item = space.get(i);
                rrf.merge(item.chunkId(), 1.0D / (RRF_K + i + 1), Double::sum);
                items.putIfAbsent(item.chunkId(), item);
            }
        }
        List<ScoredHit> fused = new ArrayList<>(items.values());
        fused.sort(Comparator
                .comparingDouble((ScoredHit item) -> rrf.getOrDefault(item.chunkId(), 0.0D)).reversed()
                .thenComparing(item -> item.hit().score(), Comparator.reverseOrder()));
        return fused;
    }
}
