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
        return merge(spaceLists, topK, Map.of());
    }

    /**
     * 按文档限额合并（E2）。
     *
     * <p>限额在截断 topK 之前施加：降序列表天然保留最高分，单文档顶多占 N 条。
     *
     * @param perDocLimits kbId → 单文档上限；0 或缺失 = 该库不限额。
     *        全 0 / 空 Map = 行为与旧版逐条一致（回滚口径）。
     */
    static List<ScoredHit> merge(List<List<ScoredHit>> spaceLists, int topK,
                                 Map<String, Integer> perDocLimits) {
        List<ScoredHit> merged = spaceLists.size() == 1
                ? spaceLists.get(0)
                : fuseByRank(spaceLists);
        boolean limitOn = perDocLimits != null && !perDocLimits.isEmpty();
        List<ScoredHit> hits = new ArrayList<>(Math.min(merged.size(), topK));
        Map<String, Integer> kept = new HashMap<>();
        for (ScoredHit item : merged) {
            if (hits.size() >= topK) {
                break;
            }
            if (limitOn) {
                int limit = perDocLimits.getOrDefault(item.hit().kbId(), 0);
                if (limit > 0) {
                    String key = item.hit().kbId() + "/" + item.hit().documentId();
                    int count = kept.getOrDefault(key, 0);
                    if (count >= limit) {
                        continue;
                    }
                    kept.put(key, count + 1);
                }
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
        List<ScoredHit> fused = new ArrayList<>(items.size());
        for (ScoredHit item : items.values()) {
            // 跨空间时把 RRF 分回填给命中项（单空间走不到这里，rrfScore 恒 null）
            fused.add(new ScoredHit(item.hit().withRrfScore(rrf.get(item.chunkId())), item.chunkId()));
        }
        fused.sort(Comparator
                .comparingDouble((ScoredHit item) -> rrf.getOrDefault(item.chunkId(), 0.0D)).reversed()
                .thenComparing(item -> item.hit().score(), Comparator.reverseOrder()));
        return fused;
    }
}
