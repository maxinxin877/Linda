package com.minicoze.sdk.example;

import com.minicoze.sdk.MinicozeClient;
import com.minicoze.sdk.exception.MinicozeException;
import com.minicoze.sdk.model.request.RunRequest;
import com.minicoze.sdk.retry.RetryPolicy;

/**
 * 示例 3：异常处理、重试策略、自定义 traceId。
 *
 * <p>本示例<b>不依赖服务端一定能成功</b>，四种情形都会演示一遍：
 * <ol>
 *   <li>正常调用（自定义 traceId）</li>
 *   <li>非法 traceId —— 本地就被拦住，不会发请求</li>
 *   <li>错误 API Key —— 401 + 40101，不可重试</li>
 *   <li>关闭重试的效果</li>
 * </ol>
 *
 * <p>运行前先设置环境变量 {@code MINICOZE_API_KEY}。
 */
public final class ErrorHandlingExample {

    private static final String AGENT_ID = "100";

    /** 自己指定的 traceId：32 位小写十六进制，可拿去查服务端日志 */
    private static final String MY_TRACE_ID = "0a1b2c3d4e5f60718293a4b5c6d7e8f9";

    public static void main(String[] args) {
        String apiKey = System.getenv("MINICOZE_API_KEY");
        if (apiKey == null || apiKey.isBlank()) {
            System.err.println("请先设置环境变量 MINICOZE_API_KEY=sk-xxxx");
            return;
        }

        MinicozeClient client = MinicozeClient.builder()
                .baseUrl("http://localhost:8080/api")
                .apiKey(apiKey)
                .build();

        // ===== 1. 正常调用，带上自定义 traceId =====
        System.out.println("=== 1. 自定义 traceId ===");
        try {
            var resp = client.run(AGENT_ID, RunRequest.of("你好"), MY_TRACE_ID);
            System.out.println("成功，content 长度 = "
                    + (resp == null || resp.content() == null ? 0 : resp.content().length()));
            System.out.println("用这个 traceId 去服务端日志里搜，能对上同一笔调用：" + MY_TRACE_ID);
        } catch (MinicozeException e) {
            print(e);
        }

        // ===== 2. 非法 traceId：本地校验就抛 IllegalArgumentException，不发请求 =====
        System.out.println();
        System.out.println("=== 2. 非法 traceId ===");
        try {
            client.run(AGENT_ID, RunRequest.of("你好"), "abc");
        } catch (IllegalArgumentException e) {
            // 故意不交给服务端兜底：服务端只会静默重新生成，你的自定义值被悄悄丢掉
            System.out.println("本地已拦截：" + e.getMessage());
        }

        // ===== 3. 错误 API Key：401 + 40101，不可重试 =====
        System.out.println();
        System.out.println("=== 3. 错误 API Key（关闭重试，立刻失败）===");
        MinicozeClient badClient = MinicozeClient.builder()
                .baseUrl("http://localhost:8080/api")
                .apiKey("sk-00000000000000000000000000000000")
                // 关掉重试：鉴权失败重试一万次也一样，只会白等十几秒
                .retryPolicy(RetryPolicy.disabled())
                .build();
        try {
            badClient.run(AGENT_ID, RunRequest.of("你好"));
            System.out.println("竟然成功了？不应该");
        } catch (MinicozeException e) {
            print(e);
        }
    }

    /**
     * 所有失败（网络 / 非 2xx / 业务码非 0 / error 帧）都收敛成这一个异常类型。
     */
    private static void print(MinicozeException e) {
        System.out.println("httpStatus = " + e.getHttpStatus() + "   (0 = 网络层失败)");
        System.out.println("code       = " + e.getCode() + "   (-1 = 网络层失败)");
        System.out.println("traceId    = " + e.getTraceId() + "   (排查时直接给服务端)");
        System.out.println("message    = " + e.getMessage());
        System.out.println("retryable  = " + e.isRetryable());
        if (e.isRetryable()) {
            System.out.println("  → 可重试：429 / 5xx，交给 RetryPolicy 自动退避");
        } else {
            System.out.println("  → 不可重试：鉴权 / 参数类错误，重试无意义");
        }
    }

    private ErrorHandlingExample() {
    }
}
