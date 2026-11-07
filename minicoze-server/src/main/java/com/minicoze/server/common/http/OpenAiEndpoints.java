package com.minicoze.server.common.http;

/**
 * OpenAI 兼容端点的 URL 归一化。
 *
 * <p>为什么放在 common：同一段规则原本在 knowledge（DirectEmbedder）和
 * modelmanagement（ModelProbeServiceImpl）各写了一份，只改一处就会漂移 ——
 * 实际故障就是这样产生的：探活那侧拼出 {@code /embeddings/embeddings} 回 404，
 * 而实际向量化那侧是对的，于是「探活失败但文档能正常切片」，极难排查。
 *
 * <p>本类只做字符串处理，不发起请求，也不解析域名，因此没有 SSRF 风险面。
 */
public final class OpenAiEndpoints {

    private OpenAiEndpoints() {
    }

    /**
     * 拼向量化端点。
     *
     * <p>约定 baseUrl 是 OpenAI 兼容根路径（{@code https://host/v1}）；
     * 但配置里也可能直接填了完整端点，此时不能再拼一次，否则变成
     * {@code /embeddings/embeddings}，上游回 404。
     *
     * @param baseUrl 根路径或完整端点，容忍结尾多余的斜杠
     * @return 可直接 POST 的完整端点
     */
    public static String embeddingsUri(String baseUrl) {
        String base = trimTrailingSlashes(baseUrl);
        return base.endsWith("/embeddings") ? base : base + "/embeddings";
    }

    /**
     * 拼对话补全端点。规则同 {@link #embeddingsUri}。
     *
     * @param baseUrl 根路径或完整端点
     * @return 可直接 POST 的完整端点
     */
    public static String chatCompletionsUri(String baseUrl) {
        String base = trimTrailingSlashes(baseUrl);
        return base.endsWith("/chat/completions") ? base : base + "/chat/completions";
    }

    /**
     * 去掉结尾所有斜杠。
     *
     * <p>配成 {@code http://localhost:8000/} 会拼出 {@code //ai/...}（部分网关不认），
     * 配成 {@code http://localhost:8000/ai} 拼出 {@code /ai/ai/...}。
     */
    public static String trimTrailingSlashes(String value) {
        String trimmed = value == null ? "" : value.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }
}
