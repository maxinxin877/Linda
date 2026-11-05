package com.minicoze.server.openapi;

/**
 * 当前请求的 API Key 身份上下文（ThreadLocal）。
 *
 * <p>由 {@link ApiKeyAuthFilter} 在鉴权通过后绑定，请求结束时在 finally 里清理。
 *
 * <p>⚠️ <b>必须在 finally 里 {@link #clear()}</b>：Tomcat 线程池复用线程，
 * 不清理会把上一个请求的 Key 身份泄漏给下一个不相干请求 —— 表现为
 * 「A 用户的调用记到了 B 用户账上」，是最难查的一类污染。
 *
 * <p>⚠️ <b>跨线程不自动传递</b>：SSE / 线程池场景须显式传值，
 * 直接 {@code CompletableFuture.supplyAsync(...)} 会拿到 null。
 */
public final class ApiKeyContext {


    // 一条请求对应的 Key 身份快照（不可变）
    public record Identity(Long apiKeyId,
                           Long userId,
                           String keyPrefix,
                           Integer qpsLimit,
                           Integer dailyLimit) {
    }

    private static final ThreadLocal<Identity> HOLDER = new ThreadLocal<>();

    private ApiKeyContext() {
    }

    //绑定身份到当前线程
    public static void bind(Identity identity) {
        HOLDER.set(identity);
    }

    //读取身份：不走api key通道
    public static Identity current() {
        return HOLDER.get();
    }

    //快捷取key id:没有身份返回null
    public static Long currentApiKeyId() {
        Identity identity = current();
        return identity == null ? null : identity.apiKeyId();
    }

    //取userid:没有身份返回null
    public static Long currentUserId() {
        Identity identity = current();
        return identity == null ? null : identity.userId();
    }

    //清理当前线程
    public static void clear() {
        HOLDER.remove();
    }
}
