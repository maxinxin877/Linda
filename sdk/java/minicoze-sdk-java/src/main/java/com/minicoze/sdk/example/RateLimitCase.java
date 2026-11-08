package com.minicoze.sdk.example;

import com.minicoze.sdk.MinicozeClient;

import com.minicoze.sdk.exception.MinicozeException;
import com.minicoze.sdk.handler.StreamHandler;
import com.minicoze.sdk.model.request.RunRequest;
import com.minicoze.sdk.retry.RetryPolicy;

/**
 * 专门验证：SDK 的 stream() 遇到 429 时，能不能正确识别
 * （服务端此时返回的是 JSON，不是 SSE —— 识别错了会卡死或静默结束）
 */
public class RateLimitCase {

    // Key 从环境变量读取，仓库里不落明文（架构文档 §13 验收项）
    private static final String API_KEY = System.getenv("MINICOZE_API_KEY");

    // agentId 也走环境变量：不同环境可用的 Agent 不一样，写死会让示例换个环境就跑不通
    private static final String AGENT_ID = System.getenv().getOrDefault("MINICOZE_AGENT_ID", "123");

    public static void main(String[] args) {
        // 中文 Windows 控制台默认 GBK，示例输出会乱码；统一按 UTF-8 输出
        System.setOut(new java.io.PrintStream(System.out, true, java.nio.charset.StandardCharsets.UTF_8));
        if (API_KEY == null || API_KEY.isBlank()) {
            System.err.println("请先设置环境变量 MINICOZE_API_KEY=sk-xxxx"
                    + "（IDEA: Run → Edit Configurations → Environment variables）");
            return;
        }
        MinicozeClient client = MinicozeClient.builder()
                .baseUrl(System.getenv().getOrDefault("MINICOZE_BASE_URL", "http://localhost:8080/api"))
                .apiKey(API_KEY)
                // 关掉重试，否则会退避重试 3 轮，等十几秒才抛
                .retryPolicy(RetryPolicy.disabled())
                .build();

        // 前提：该 Key 的 daily_limit 已调小到今天已用次数以下，必被限流
        try {
            client.stream(AGENT_ID, RunRequest.of("hi"), new StreamHandler() {
            });
            System.out.println("[quota-case] 没被限流？不应该");
        } catch (MinicozeException e) {
            System.out.println("[quota-case] code=" + e.getCode()
                    + " httpStatus=" + e.getHttpStatus()
                    + " traceId=" + e.getTraceId()
                    + " msg=" + e.getMessage());
        }
    }

}
