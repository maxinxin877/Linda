package com.minicoze.sdk;

import com.minicoze.sdk.exception.MinicozeException;
import com.minicoze.sdk.handler.StreamHandler;
import com.minicoze.sdk.model.request.RunRequest;
import com.minicoze.sdk.retry.RetryPolicy;

/**
 * 专门验证：SDK 的 stream() 遇到 429 时，能不能正确识别
 * （服务端此时返回的是 JSON，不是 SSE —— 识别错了会卡死或静默结束）
 */
public class RateLimitCase {

    private static final String API_KEY = "sk-plso6kjyy4yjff4x1wv2pcl1purdw3yo";
    private static final String AGENT_ID = "123";

    public static void main(String[] args) {
        MinicozeClient client = MinicozeClient.builder()
                .baseUrl("http://localhost:8080/api")
                .apiKey(API_KEY)
                // 关掉重试，否则会退避重试 3 轮，等十几秒才抛
                .retryPolicy(RetryPolicy.disabled())
                .build();

        // 第一次：消耗掉唯一的名额
        client.stream(AGENT_ID, RunRequest.of("hi"), new StreamHandler() {
        });
        System.out.println("[1st] 正常通过");

        // 第二次：同一秒内，必被限流
        try {
            client.stream(AGENT_ID, RunRequest.of("hi"), new StreamHandler() {
            });
            System.out.println("[429-case] 没被限流？不应该");
        } catch (MinicozeException e) {
            System.out.println("[429-case] code=" + e.getCode()
                    + " httpStatus=" + e.getHttpStatus()
                    + " traceId=" + e.getTraceId()
                    + " msg=" + e.getMessage());
        }
    }
}
