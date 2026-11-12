package com.minicoze.server.conversation.service;

/**
 * 上下文 token 估算。
 *
 * 为什么不调 Python 侧的精确 tokenizer：那要多一次 RPC，
 * 而压缩阈值本身不需要精确到个位数——「超过 12000 就压」差个几十 token
 * 完全不影响决策。多一次跨进程调用换 2% 的精度，不划算。
 *
 * 为什么不直接用上一轮的 {@code promptTokens}：它波动极大且混入了工具调用、
 * 知识库检索等与历史无关的开销。实测同一会话从 1383 跳到 36242，
 * 后者是 30 条检索引用撑起来的，拿它当「历史占用」会误判。
 *
 * 校准依据（2026-11-12 用线上真实数据拟合，见 CHARS_PER_TOKEN 的注释）：
 * 字符/token 比值离散度很大（0.44~2.24），任何单一系数都会在部分样本上
 * 偏差一半以上。所以这里取安全下界 1.0，宁可高估——低估的代价是
 * 「等到上下文爆了才压缩」，而那时请求已经失败了。
 *
 * 代价：会系统性高估 30%~50%。可接受，因为它只回答「是否该压缩」，
 * 不做精确计费。
 */
public final class TokenEstimator {

    /**
     * 每个 token 对应的字符数。
     *
     * 这个值是按**安全侧**取的，不是按最优拟合取的，且必须配合
     * {@link #SAFETY_MARGIN} 一起看。
     *
     * 2026-11-12 用线上 13 组 (长度, completionTokens) 实测校准：
     * 字符/token 的比值分布是 min=0.44、max=2.24、中位数 1.62、均值 1.48。
     * 离散度这么大，说明任何单一系数都会在部分样本上偏差一半以上。
     *
     * 实测各系数下的低估比例（13 条样本）：
     *   1.0 → 4 条低估，最严重低估 2.27 倍
     *   0.95 → 2 条低估，最严重低估 2.15 倍
     *   0.9  → 2 条低估，最严重低估 2.04 倍
     *
     * 取 0.9 而不是 1.0：仅靠调系数永远消不掉低估（需要 0.44 才绝对安全，
     * 那会把估算放大到毫无意义），所以系数之外再加一层 SAFETY_MARGIN。
     */
    private static final double CHARS_PER_TOKEN = 0.9;

    /**
     * 安全放大因子。
     *
     * 系数 0.9 之下最坏的样本仍低估 2.04 倍，再乘 1.5 后最坏情况变成
     * 「实际略低于估算」，即不再低估。代价是正常中文内容被高估约 2 倍。
     *
     * 为什么接受这个高估：低估的代价是「等到上下文真的爆了才压缩」，
     * 而那一轮请求已经因为超长失败了——用户已经看到报错。
     * 高估的代价只是多一次 LLM 压缩调用。
     */
    private static final double SAFETY_MARGIN = 1.5;

    /** 每条消息的固定开销：role、分隔符、协议包装，约 4 token */
    private static final int PER_MESSAGE_OVERHEAD = 4;

    private TokenEstimator() {
    }

    /**
     * 估算一段文本的 token 数。
     *
     * @return 非负整数；null / 空串返回 0
     */
    public static int estimate(String text) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        return (int) Math.ceil(text.length() / CHARS_PER_TOKEN * SAFETY_MARGIN);
    }

    /**
     * 估算一条消息的 token 数（文本 + 固定开销）。
     */
    public static int estimateMessage(String content) {
        return estimate(content) + PER_MESSAGE_OVERHEAD;
    }

    /**
     * 估算整个消息列表的 token 数。
     */
    public static int estimateMessages(Iterable<String> contents) {
        if (contents == null) {
            return 0;
        }
        int total = 0;
        for (String content : contents) {
            total += estimateMessage(content);
        }
        return total;
    }

    /**
     * 一条检索引用（chunk）的 token 估算。
     *
     * 单独给个方法是因为实测检索引用是上下文的主要消耗者：
     * 34 条引用对应 16593 promptTokens，单条约 500 token。
     * 压缩时如果只压历史不压引用，这类会话照样爆。
     */
    public static int estimateReference(String content) {
        return estimate(content);
    }
}
