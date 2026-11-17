package com.minicoze.server.knowledge.support;

/**
 * 检索默认参数的共享常量。
 *
 * <p>检索侧（{@code RetrieverServiceImpl}）与知识库侧（{@code KnowledgeBaseServiceImpl}
 * 计算生效值）都要用同一份默认值，避免两处各写一个 5 / 0.35 之后走偏。
 */
public final class RetrieveDefaults {

    /** 全局默认召回条数 */
    public static final int TOP_K = 5;

    /** 全局默认最小相似度：百炼 text-embedding-v4 的实测值，换 Embedding 模型要重标 */
    public static final double MIN_SCORE = 0.35D;

    /**
     * 全局默认混合检索权重：0 = 纯向量。
     *
     * <p>🔴 默认必须是 0 而不是 0.5：词法路（SQL 预筛 + bigram）没有评估基线，
     * 默认开混合 = 上线即降级，而降级后的效果差异用户看不出，只会以为「没生效」。
     * 有评估数据后再用库级配置显式打开。
     */
    public static final double HYBRID_ALPHA = 0.0D;

    private RetrieveDefaults() {
    }
}
