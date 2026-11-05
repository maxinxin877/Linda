package com.minicoze.sdk.example;

import com.fasterxml.jackson.databind.JsonNode;
import com.minicoze.sdk.MinicozeClient;
import com.minicoze.sdk.handler.StreamHandler;
import com.minicoze.sdk.model.request.RunRequest;

/**
 * 示例 2：流式调用 {@code /stream}，演示全部 7 个回调。
 *
 * <p>三个要点：
 * <ol>
 *   <li>{@code stream()} <b>阻塞当前线程</b>，直到收到 {@code done} 或抛异常</li>
 *   <li>回调在调用线程上同步执行，别在里面做耗时操作，否则会卡住读流</li>
 *   <li>{@code delta} 是<b>增量</b>，要自己累加</li>
 * </ol>
 *
 * <p>运行前先设置环境变量 {@code MINICOZE_API_KEY}。
 */
public final class StreamExample {

    private static final String AGENT_ID = "100";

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

        StringBuilder content = new StringBuilder();

        // 真实使用中，这个调用应该放在自己的线程里，别阻塞 Web 请求线程
        client.stream(AGENT_ID, RunRequest.of("你好"), new StreamHandler() {

            @Override
            public void onStart(JsonNode data) {
                if (data == null) {
                    return;
                }
                // messageId 恒 null，traceId 才是可追溯的标识
                System.out.println("[start] traceId=" + data.path("traceId").asText());
            }

            @Override
            public void onDelta(JsonNode data) {
                if (data == null) {
                    return;
                }
                String delta = data.path("delta").asText("");
                content.append(delta);
                System.out.print(delta);
                System.out.flush();
            }

            @Override
            public void onToolCall(JsonNode data) {
                if (data == null) {
                    return;
                }
                System.out.println("\n[tool_call] " + data.path("toolName").asText()
                        + " id=" + data.path("toolCallId").asText());
            }

            @Override
            public void onToolResult(JsonNode data) {
                if (data == null) {
                    return;
                }
                // 注意：status=FAILED 时流不会中断，模型会基于错误信息继续作答
                System.out.println("[tool_result] status=" + data.path("status").asText()
                        + " " + data.path("durationMs").asInt() + "ms"
                        + " -> " + data.path("resultPreview").asText(""));
            }

            @Override
            public void onReference(JsonNode data) {
                if (data == null) {
                    return;
                }
                System.out.println("\n[reference] " + data.path("docName").asText()
                        + " chunk=" + data.path("chunkId").asText()
                        + " score=" + data.path("score").asDouble());
            }

            @Override
            public void onDone(JsonNode data) {
                // 收到 done 才算真正成功，这是本 SDK 的唯一成功判据
                if (data == null) {
                    System.out.println("\n[done]");
                    return;
                }
                System.out.println("\n[done] totalTokens=" + data.path("totalTokens").asInt()
                        + " prompt=" + data.path("promptTokens").asInt()
                        + " completion=" + data.path("completionTokens").asInt()
                        + " ttft=" + data.path("ttftMs").asInt() + "ms"
                        + " duration=" + data.path("durationMs").asInt() + "ms");
            }

            @Override
            public void onError(JsonNode data) {
                // 这里只做现场记录，SDK 在回调结束后会抛 MinicozeException
                System.out.println("\n[error] code=" + (data == null ? "?" : data.path("code").asText())
                        + " message=" + (data == null ? "" : data.path("message").asText("")));
            }
        });

        System.out.println();
        System.out.println("[stream] 累计收到正文 " + content.length() + " 字符");
    }

    private StreamExample() {
    }
}
