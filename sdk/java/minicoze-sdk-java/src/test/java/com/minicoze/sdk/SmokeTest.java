package com.minicoze.sdk;

import com.fasterxml.jackson.databind.JsonNode;
import com.minicoze.sdk.exception.MinicozeException;
import com.minicoze.sdk.handler.StreamHandler;
import com.minicoze.sdk.model.request.RunRequest;
import com.minicoze.sdk.model.response.RunResponse;

public class SmokeTest {
    private static final String API_KEY = "sk-plso6kjyy4yjff4x1wv2pcl1purdw3yo";

    //    private static final String API_KEY = "sk-这里换你真实的 Key";
    private static final String AGENT_ID = "123";

    public static void main(String[] args) {

        MinicozeClient client = MinicozeClient.builder()
                .baseUrl("http://localhost:8080/api")
                .apiKey(API_KEY)
                .build();

        // ===== 1. 同步 =====
        RunResponse resp = client.run(AGENT_ID, RunRequest.of("你好"));
        System.out.println("[run] messageId = " + resp.messageId());
        System.out.println("[run] content   = " + resp.content());
        System.out.println("[run] tokens    = " + resp.usage().totalTokens());

        // ===== 2. 流式 =====
        StringBuilder collected = new StringBuilder();
        client.stream(AGENT_ID, RunRequest.of("你好"), new StreamHandler() {
            @Override
            public void onStart(JsonNode data) {
                System.out.println("\n[start] messageId=" + data.path("messageId").asText());
            }

            @Override
            public void onDelta(JsonNode data) {
                String delta = data.path("delta").asText();
                collected.append(delta);
                System.out.print(delta);
            }

            @Override
            public void onToolCall(JsonNode data) {
                System.out.println("\n[tool_call] " + data.path("toolName").asText());
            }

            @Override
            public void onReference(JsonNode data) {
                System.out.println("\n[reference] " + data.path("docName").asText());
            }

            @Override
            public void onDone(JsonNode data) {
                System.out.println("\n[done] totalTokens=" + data.path("totalTokens").asInt());
            }

            @Override
            public void onError(JsonNode data) {
                System.out.println("\n[error] " + data);
            }
        });
        System.out.println("[stream] 聚合长度 = " + collected.length());

        // ===== 3. 错误路径：假 Key =====
        try {
            MinicozeClient bad = MinicozeClient.builder()
                    .baseUrl("http://localhost:8080/api")
                    .apiKey("sk-00000000000000000000000000000000")
                    .retryPolicy(com.minicoze.sdk.retry.RetryPolicy.disabled())
                    .build();
            bad.run(AGENT_ID, RunRequest.of("你好"));
            System.out.println("[error-case] 竟然成功了？不应该");
        } catch (MinicozeException e) {
            System.out.println("[error-case] httpStatus=" + e.getHttpStatus()
                    + " code=" + e.getCode()
                    + " traceId=" + e.getTraceId()
                    + " msg=" + e.getMessage());
        }
    }
}
