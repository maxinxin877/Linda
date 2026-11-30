package demo;

import com.fasterxml.jackson.databind.JsonNode;
import com.minicoze.sdk.MinicozeClient;
import com.minicoze.sdk.exception.MinicozeException;
import com.minicoze.sdk.model.request.RunRequest;
import com.minicoze.sdk.model.response.Reference;
import com.minicoze.sdk.model.response.RunResponse;
import com.minicoze.sdk.model.response.Usage;
import com.minicoze.sdk.handler.StreamHandler;

/**
 * MiniCoze Java SDK 示例工程：同步 + 流式 + 错误处理。
 *
 * <p>用法：
 * <pre>
 *   # 先把 SDK 装进本地仓库
 *   cd sdk/java/minicoze-sdk-java &amp;&amp; mvn install -DskipTests
 *
 *   cd sdk/demo/java-demo
 *   MINICOZE_API_KEY=sk-xxx mvn compile exec:java
 * </pre>
 *
 * <p>可选参数：[问题] [智能体ID]
 * <pre>
 *   mvn compile exec:java -Dexec.args="你好"
 *   mvn compile exec:java -Dexec.args="你好 2119381890632253441"
 * </pre>
 *
 * <p>与另外两个 demo 的区别：Java 的 {@link RunResponse} 已经把后端的 data
 * 拆出来了，所以直接用 {@code resp.content()}，不用再点 {@code data} 一层。
 */
public final class Main {

    private static final String DEFAULT_QUESTION = "你们的退货政策是什么";

    public static void main(String[] args) {
        String baseUrl = env("MINICOZE_BASE_URL", "http://localhost:8080/api");
        String apiKey = env("MINICOZE_API_KEY", "");

        if (apiKey.isBlank()) {
            System.err.println("请先设置环境变量 MINICOZE_API_KEY");
            System.exit(1);
        }

        String question = args.length > 0 ? args[0] : DEFAULT_QUESTION;
        String agentId = args.length > 1 ? args[1] : null;

        MinicozeClient client = MinicozeClient.builder()
                .baseUrl(baseUrl)
                .apiKey(apiKey)
                .build();

        try {
            System.out.println("=== 同步调用 ===");
            System.out.println("  base_url=" + baseUrl
                    + "  agent_id=" + (agentId == null ? "(由 Key 决定)" : agentId));

            RunRequest request = RunRequest.of(question);
            RunResponse resp = agentId == null
                    ? client.run(request)
                    : client.run(agentId, request);

            System.out.println("  回答: " + resp.content());
            if (resp.references() != null) {
                for (Reference ref : resp.references()) {
                    System.out.println("  [引用] " + ref.docName() + " score=" + ref.score());
                }
            }
            printUsage(resp.usage());
            System.out.println("  requestId=" + resp.requestId());

            System.out.println();
            System.out.println("=== 流式调用 ===");
            StringBuilder collected = new StringBuilder();
            StreamHandler handler = new StreamHandler() {
                @Override
                public void onDelta(JsonNode data) {
                    String delta = data.path("delta").asText("");
                    if (!delta.isEmpty()) {
                        collected.append(delta);
                        System.out.print(delta);
                        System.out.flush();
                    }
                }

                @Override
                public void onReference(JsonNode data) {
                    System.out.println();
                    System.out.println("  [引用] " + data.path("docName").asText());
                }

                @Override
                public void onError(JsonNode data) {
                    System.out.println();
                    System.out.println("  [失败] code=" + data.path("code").asInt()
                            + " message=" + data.path("message").asText());
                }
            };

            if (agentId == null) {
                client.stream(request, handler);
            } else {
                client.stream(agentId, request, handler);
            }

            System.out.println();
            System.out.println("  累计 " + collected.length() + " 字");

        } catch (MinicozeException ex) {
            // 401 / 429 / 业务码非 0 都抛这个，字段够定位问题
            System.err.println();
            System.err.println("调用失败: code=" + ex.getCode()
                    + " http=" + ex.getHttpStatus()
                    + " traceId=" + ex.getTraceId()
                    + " message=" + ex.getMessage());
            System.exit(2);
        }
    }

    private static void printUsage(Usage usage) {
        if (usage == null) {
            System.out.println("  usage: (无)");
            return;
        }
        System.out.println("  usage: prompt=" + usage.promptTokens()
                + " completion=" + usage.completionTokens()
                + " total=" + usage.totalTokens()
                + " ttft=" + usage.ttftMs() + "ms");
    }

    private static String env(String key, String fallback) {
        String value = System.getenv(key);
        return value == null || value.isBlank() ? fallback : value;
    }

    private Main() {
    }
}
