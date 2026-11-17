package com.minicoze.server.knowledge.service.impl;

import java.util.HashMap;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * 混合检索的分数融合。
 *
 * 融合公式：{@code fused = α·lexical + (1-α)·vector}（加权和，不做 min-max 归一化）。
 *
 * 为什么不做 min-max 归一化：归一化把分数变成「候选集内的相对名次」，
 * 于是
 * - 只有一个候选时 min= max → 归一化全为 0，融合分变成 0（毫无信息）；
 * - 所有候选同分时同样全为 0。
 * 这两种情况都会让对外暴露的 {@code fusedScore} 变成「0 或无意义」的数字，
 * 而排序本身并没有任何变化。两路分数本来就在 [0,1]（余弦相似度 / 命中词占比），
 * 加权和既能直接排序，数值也可读。
 *
 * 加权和的两个前提：α∈[0,1]（调用方保证），两路分数同量纲（都在 [0,1]）。
 */
@Component
public class ScoreFusion {

    /**
     * 融合两路分数。
     *
     * α=0 时直接返回向量分（不新建 Map 语义上的空融合）：输出与现网逐条一致。
     *
     * 返回的是**两路的并集**：只出现在词法路的 chunkId 也会进结果（向量分按 0 计）。
     * 调用方若只想融合向量候选集，必须先把词法表裁到向量候选集内 ——
     * 否则这些「进不了输出」的候选会拉低真正候选的融合分。
     *
     * @param vector  chunkId → 向量分
     * @param lexical chunkId → 词法分（可为部分 chunk）
     * @param alpha   词法权重 0~1
     * @return chunkId → 融合分
     */
    public Map<Long, Double> fuse(Map<Long, Double> vector, Map<Long, Double> lexical, double alpha) {
        Map<Long, Double> result = new HashMap<>();
        if (alpha <= 0.0D) {
            result.putAll(vector);
            return result;
        }
        for (Map.Entry<Long, Double> entry : vector.entrySet()) {
            Double lexicalScore = lexical.get(entry.getKey());
            // 没命中词法的切片不能拿「原向量分」当融合分：
            //    否则 α>0 时它反而比真正命中词法的切片分高（权重被绕过）。
            result.put(entry.getKey(),
                    alpha * (lexicalScore == null ? 0.0D : lexicalScore)
                            + (1.0D - alpha) * entry.getValue());
        }
        for (Map.Entry<Long, Double> entry : lexical.entrySet()) {
            Double vectorScore = vector.get(entry.getKey());
            if (vectorScore == null) {
                // 只在词法路出现的 chunk：向量分按 0 计（它没通过向量检索的阈值/名额）
                result.put(entry.getKey(), alpha * entry.getValue());
            }
        }
        return result;
    }
}
