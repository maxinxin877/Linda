package com.minicoze.server.mock;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 确定性 mock 向量：<b>主题锚点表示</b>（topic anchors）+ 关键词微扰。
 *
 * <p><b>为什么不是「关键词指示袋」</b>：指示袋的余弦是 {@code |A∩B| / sqrt(|A|·|B|)}，
 * 分母里带着 chunk 自身的关键词数，于是<b>短 query 对长 chunk 天然被稀释</b>——
 * 实测「退货政策」对 5 关键词 chunk 只有 ≈0.63，低于 RAG 默认 minScore 0.7，
 * 端到端检索会命中 0 条，看起来像 RAG 链路坏了。主题锚点表示里，
 * 语义方向由「主题」决定，与文本长度、命中个数无关：
 * 相关文本余弦高（≈0.9），无关文本≈0。
 *
 * <p><b>表示方法</b>：
 * <ol>
 *   <li>把关键词表分成若干<b>主题</b>（近义词同主题，如 退货/退款/退换货/售后 同属「退货售后」）；
 *       每个主题有一个由 FNV-1a 哈希 + SplitMix64 导出的<b>单位锚点向量</b>（确定性，跨进程一致）。</li>
 *   <li>文本按最长词优先扫描，命中的关键词归入所属主题；命中关键词最多的主题是<b>主导主题</b>
 *       （并列取主题表靠前者），其余命中主题按 {@code 0.25 × 命中占比} 计入。</li>
 *   <li>向量 = Σ 主题权重 × (主题锚点 + 0.15 × Σ 命中关键词的关键词锚点)，
 *       最后 L2 归一化。关键词锚点只做微小扰动，用来区分同主题下的不同措辞，
 *       不改变主题方向。</li>
 *   <li>文本一个关键词都没命中时，退化为「文本哈希导出的随机单位向量」，
 *       与所有主题近似正交 → 无关文本余弦≈0。</li>
 * </ol>
 *
 * <p><b>确定性保证</b>：全部由整数运算（SplitMix64）导出，不使用 {@code java.util.Random}，
 * 同一 (text, dim) 恒得同一向量，跨 JVM 进程、跨机器字节一致。
 *
 * <p><b>与测试夹具的关系</b>：{@code StubModelCatalogConfig#vectorOf} 是<b>另一套</b>实现
 * （英文关键词 {@code {return, refund, policy}} 的指示袋 + 同款 FNV-1a 微噪声），
 * 只在「用哈希噪声保证向量非零」这一点上与本类一致；两者相似度分布不通用，
 * 断言本类行为请看 {@code MockEmbeddingVectorsTest}。
 *
 * <p>包级私有：仅供本包内的 mock 服务与同包测试使用。
 */
final class MockEmbeddingVectors {

    /**
     * 主题：近义词/同义词共享一个语义方向（主题锚点）。
     *
     * <p>主题顺序即<b>并列时的优先级</b>（命中数相同时靠前者当主导主题），不要随意调整。
     */
    record Topic(String name, List<String> keywords) {
    }

    /** 主题表：关键词 → 主题 */
    static final List<Topic> TOPICS = List.of(
            new Topic("退货售后", List.of("无理由退货", "退货", "退款", "退换货", "退换", "换货", "售后")),
            new Topic("政策规则", List.of("政策", "规则", "说明", "条款", "流程")),
            new Topic("价格优惠", List.of("价格", "优惠", "优惠券", "折扣", "积分", "费用", "活动")),
            new Topic("订单物流", List.of("订单", "物流", "发货", "配送", "签收", "库存", "商品", "规格", "快递")),
            new Topic("发票票据", List.of("发票", "票据")),
            new Topic("账户安全", List.of("账户", "账号", "登录", "密码", "实名", "注销", "隐私", "权限")),
            new Topic("会员签到", List.of("会员", "签到", "等级")),
            new Topic("安装使用", List.of("安装", "使用", "卸载")),
            new Topic("故障维修", List.of("故障", "维修", "报错", "异常")),
            new Topic("客服工单", List.of("客服", "工单", "投诉", "咨询")),
            new Topic("模型管理", List.of("注册", "模型", "部署", "推理", "训练", "微调", "参数", "令牌", "调用")),
            new Topic("提问方式", List.of("如何", "怎么", "怎样", "为什么", "什么", "哪里")),
            new Topic("数据库", List.of("数据库", "索引", "事务", "主键", "表结构")),
            new Topic("网络协议", List.of("协议", "端口", "握手", "心跳", "报文", "网关")));

    /** 非主导主题的权重（相对主导主题，再按命中占比折算） */
    private static final double SECONDARY_TOPIC_WEIGHT = 0.25d;

    /** 关键词微扰权重：区分同主题下的不同措辞，不改变主题方向 */
    private static final double KEYWORD_WEIGHT = 0.15d;

    /** 关键词 → 所属主题名 */
    private static final Map<String, String> KEYWORD_TOPIC = new LinkedHashMap<>();

    /** 全部关键词，按长度降序（长词优先：避免「无理由退货」与「退货」被重复命中） */
    private static final List<String> KEYWORDS_BY_LENGTH_DESC;

    static {
        List<String> all = new ArrayList<>();
        for (Topic topic : TOPICS) {
            for (String keyword : topic.keywords()) {
                KEYWORD_TOPIC.put(keyword, topic.name());
                all.add(keyword);
            }
        }
        all.sort(Comparator.comparingInt(String::length).reversed()
                .thenComparing(Comparator.naturalOrder()));
        KEYWORDS_BY_LENGTH_DESC = List.copyOf(all);
    }

    private MockEmbeddingVectors() {
    }

    /**
     * 计算文本的确定性向量。
     *
     * @param text 文本（null 视为空串）
     * @param dim  向量维度（必须 &gt; 0；跟随 modelConfigId 的 embeddingDim）
     * @return 长度为 dim 的单位向量；同一 (text, dim) 恒得同一结果
     */
    static float[] vectorOf(String text, int dim) {
        if (dim <= 0) {
            throw new IllegalArgumentException("dim must be positive: " + dim);
        }
        String lower = text == null ? "" : text.toLowerCase(Locale.ROOT);

        // 1) 最长词优先扫描，命中的关键词按主题归类
        Map<String, List<String>> hitsByTopic = new LinkedHashMap<>();
        int index = 0;
        while (index < lower.length()) {
            String matched = null;
            for (String keyword : KEYWORDS_BY_LENGTH_DESC) {
                if (lower.startsWith(keyword, index)) {
                    matched = keyword;
                    break;
                }
            }
            if (matched == null) {
                index++;
            } else {
                hitsByTopic.computeIfAbsent(KEYWORD_TOPIC.get(matched), k -> new ArrayList<>()).add(matched);
                index += matched.length();
            }
        }

        if (hitsByTopic.isEmpty()) {
            // 一个关键词都没命中：退化为文本哈希导出的随机单位向量
            //（与所有主题近似正交 → 无关文本余弦≈0；同时保证向量非零，pgvector 余弦不会 NaN）
            return unitVector(fnv1a("#text#" + lower), dim);
        }

        // 2) 主导主题：命中关键词最多者，并列取主题表靠前者
        String dominant = null;
        int dominantHits = -1;
        for (Topic topic : TOPICS) {
            List<String> hits = hitsByTopic.get(topic.name());
            if (hits != null && hits.size() > dominantHits) {
                dominantHits = hits.size();
                dominant = topic.name();
            }
        }

        // 3) 组装：主导主题满权重，其余主题按 0.25 × 命中占比
        double[] accumulator = new double[dim];
        for (Topic topic : TOPICS) {
            List<String> hits = hitsByTopic.get(topic.name());
            if (hits == null) {
                continue;
            }
            double weight = topic.name().equals(dominant)
                    ? 1.0d
                    : SECONDARY_TOPIC_WEIGHT * (hits.size() / (double) dominantHits);

            float[] topicAnchor = unitVector(fnv1a("#topic#" + topic.name()), dim);
            for (int i = 0; i < dim; i++) {
                accumulator[i] += weight * topicAnchor[i];
            }
            for (String keyword : hits) {
                float[] keywordAnchor = unitVector(fnv1a("#keyword#" + keyword), dim);
                for (int i = 0; i < dim; i++) {
                    accumulator[i] += weight * KEYWORD_WEIGHT * keywordAnchor[i];
                }
            }
        }
        return normalize(accumulator);
    }

    /**
     * 由哈希种子导出确定性单位向量（SplitMix64，纯整数运算，跨进程一致）。
     */
    private static float[] unitVector(long seed, int dim) {
        float[] vector = new float[dim];
        long state = seed;
        for (int i = 0; i < dim; i++) {
            state += 0x9E3779B97F4A7C15L;
            long z = state;
            z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
            z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
            z = z ^ (z >>> 31);
            vector[i] = (float) (((z >>> 40) / 16777215.0d) * 2.0d - 1.0d);
        }
        return normalize(vector);
    }

    /** L2 归一化（全零时返回零向量，调用方保证不会全零） */
    private static float[] normalize(double[] values) {
        double sum = 0.0d;
        for (double v : values) {
            sum += v * v;
        }
        if (sum <= 0.0d) {
            return new float[values.length];
        }
        double norm = Math.sqrt(sum);
        float[] result = new float[values.length];
        for (int i = 0; i < values.length; i++) {
            result[i] = (float) (values[i] / norm);
        }
        return result;
    }

    private static float[] normalize(float[] values) {
        double[] widened = new double[values.length];
        for (int i = 0; i < values.length; i++) {
            widened[i] = values[i];
        }
        return normalize(widened);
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
