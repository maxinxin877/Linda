package com.minicoze.server.common.http;

/**
 * 对话协议判定与端点归一化。
 *
 * 为什么单独一个类而不并进 {@link OpenAiEndpoints}：那个类被向量化复用，
 * 而 embeddings 没有 anthropic 版本（Anthropic 不提供向量化接口），
 * 把两种语义混在一起会让「anthropic 下怎么调 embeddings」这个问题无处安放。
 *
 * 为什么必须归一化而不是各处现拼：{@code OpenAiEndpoints} 的注释里记录过一次
 * 真实故障——同一段拼接规则在两处各写一份，一处漂移就出现「探活失败但文档能切片」，
 * 极难排查。协议相关的拼接同理，统一收在这里。
 */
public final class ChatEndpoints {

    /** Anthropic 协议标识，与 model_provider.protocol 的取值一致 */
    public static final String PROTOCOL_ANTHROPIC = "anthropic";

    /** Anthropic 官方要求的稳定版本头，与 modelmanagement 的探活实现保持一致 */
    public static final String ANTHROPIC_VERSION = "2023-06-01";

    private ChatEndpoints() {
    }

    /**
     * 该协议是否为 anthropic。
     *
     * null / 空白 / 未知值一律返回 false（按 openai 处理）：
     * protocol 是后期加的列，历史数据是 null，判成「未知协议」再报错
     * 会让存量 Agent 全部不可用。
     */
    public static boolean isAnthropic(String protocol) {
        return protocol != null && PROTOCOL_ANTHROPIC.equalsIgnoreCase(protocol.trim());
    }

    /**
     * 对话端点。
     *
     * <p>实测（2026-11-17，DeepSeek）：{@code https://api.deepseek.com/anthropic/v1/messages}
     * 与 {@code .../anthropic/messages} 都返回 200（上游做了路由兼容），统一用
     * {@code /v1/messages}，与官方 {@code https://api.anthropic.com} + {@code /v1/messages} 同构。
     *
     * <p>baseUrl 约定是「不含端点」（见 OpenAiEndpoints）。若用户已经把 {@code /v1}
     * 写进了 baseUrl，则只补 {@code /messages}，避免拼出 {@code /v1/v1/messages}。
     */
    public static String chatUri(String baseUrl, String protocol) {
        if (!isAnthropic(protocol)) {
            return OpenAiEndpoints.chatCompletionsUri(baseUrl);
        }
        String base = trimTrailingSlashes(baseUrl);
        if (base.endsWith("/messages")) {
            return base;
        }
        return base.endsWith("/v1") ? base + "/messages" : base + "/v1/messages";
    }

    /**
     * 鉴权请求头。
     *
     * Anthropic 用 {@code x-api-key}，不是 {@code Authorization: Bearer}；
     * 且必须带 {@code anthropic-version}，缺了上游会拒绝。
     */
    public static String apiKeyHeaderName(String protocol) {
        return isAnthropic(protocol) ? "x-api-key" : "Authorization";
    }

    /** 鉴权头的值 */
    public static String apiKeyHeaderValue(String apiKey, String protocol) {
        return isAnthropic(protocol) ? apiKey : "Bearer " + apiKey;
    }

    private static String trimTrailingSlashes(String value) {
        if (value == null) {
            return "";
        }
        String result = value;
        while (result.endsWith("/")) {
            result = result.substring(0, result.length() - 1);
        }
        return result;
    }
}
