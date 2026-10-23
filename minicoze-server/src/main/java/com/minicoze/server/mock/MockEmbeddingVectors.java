package com.minicoze.server.mock;

import java.util.List;
import java.util.Locale;

/**
 * 确定性 mock 向量：关键词袋 + FNV-1a 导出的微噪声。
 *
 * <p>与测试夹具 {@code StubModelCatalogConfig#vectorOf} 同源（同样的关键词命中规则、
 * 同样的噪声算法），保证 mock 服务与离线夹具行为一致：同一个文本恒得同一个向量。
 *
 * <p>为什么是「关键词袋」而不是真模型：
 * <ul>
 *   <li>检索链路（建库 → 分块 → 向量化 → 检索）需要<b>可断言</b>的相似度分布：
 *       命中相同关键词的 query 与 chunk 余弦显著高于默认 minScore 0.7，
 *       无关文本余弦接近 0（会被 minScore 过滤掉）。</li>
 *   <li>噪声保证向量<b>非零</b>：pgvector 遇到零向量算余弦距离会得到 NaN，
 *       排序行为不可预期。</li>
 * </ul>
 *
 * <p>包级私有：仅供本包内的 mock 服务与同包测试使用。
 */
final class MockEmbeddingVectors {

    /**
     * 前 {@code KEYWORDS.size()} 维各占一个固定关键词。
     * <p>维度 0 命中「退货」、维度 1 命中「退款」……依此类推。
     */
    static final List<String> KEYWORDS = List.of(
            "退货", "退款", "政策", "价格", "订单", "物流", "发票", "账户",
            "登录", "密码", "售后", "客服", "优惠", "库存", "商品", "规格",
            "安装", "使用", "故障", "发货", "签收", "退换", "维修", "配送",
            "签到", "积分", "会员", "优惠券", "活动", "隐私", "注销", "实名");

    private MockEmbeddingVectors() {
    }

    /**
     * 计算文本的确定性向量。
     *
     * @param text 文本（null 视为空串）
     * @param dim  向量维度（必须 &gt; 0）
     * @return 长度为 dim 的向量；同一 (text, dim) 恒得同一结果
     */
    static float[] vectorOf(String text, int dim) {
        if (dim <= 0) {
            throw new IllegalArgumentException("dim must be positive: " + dim);
        }
        float[] vector = new float[dim];
        String lower = text == null ? "" : text.toLowerCase(Locale.ROOT);
        int hit = Math.min(KEYWORDS.size(), dim);
        for (int i = 0; i < hit; i++) {
            if (lower.contains(KEYWORDS.get(i))) {
                vector[i] = 1.0f;
            }
        }
        // 确定性低幅噪声：既保证向量非零（pgvector 余弦不出现 NaN），
        // 又让两个互不相关的文本近似正交（无关 query 的分数真的接近 0，
        // 而不是和每个无关键词 chunk 都同分）。
        long seed = fnv1a(lower);
        for (int i = 0; i < vector.length; i++) {
            seed = seed * 6364136223846793005L + 1442695040888963407L;
            vector[i] += ((seed >>> 40) / 16777215.0f - 0.5f) * 0.01f;
        }
        return vector;
    }

    /** FNV-1a 64 位哈希 */
    private static long fnv1a(String value) {
        long hash = 0xcbf29ce484222325L;
        for (int i = 0; i < value.length(); i++) {
            hash ^= value.charAt(i);
            hash *= 0x100000001b3L;
        }
        return hash;
    }
}
