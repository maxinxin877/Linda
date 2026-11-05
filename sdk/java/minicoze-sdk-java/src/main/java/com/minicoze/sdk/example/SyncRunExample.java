package com.minicoze.sdk.example;

import com.minicoze.sdk.MinicozeClient;
import com.minicoze.sdk.model.request.RunRequest;
import com.minicoze.sdk.model.response.Reference;
import com.minicoze.sdk.model.response.RunResponse;
import com.minicoze.sdk.model.response.ToolCall;
import com.minicoze.sdk.model.response.Usage;

/**
 * 示例 1：同步调用 {@code /run}。
 *
 * <p>服务端内部仍以流方式执行，但会把所有帧聚合成一个 JSON 一次返回，
 * 适合「不需要逐字展示」的场景（后台任务、批量处理）。
 *
 * <p>运行前先设置环境变量：
 * <pre>{@code
 * set MINICOZE_API_KEY=sk-xxxxxxxx
 * }</pre>
 */
public final class SyncRunExample {

    /** Agent 编号，本地 dev 通道传任意值都能跑（核心 A 未接入时不做存在性校验） */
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

        // 一行式构造：只发一条 user 消息
        RunResponse resp = client.run(AGENT_ID, RunRequest.of("你好"));

        if (resp == null) {
            System.out.println("服务端返回 data 为空（业务失败时不会走到这里，会直接抛 MinicozeException）");
            return;
        }

        // messageId 恒为 null：服务端不落 message 表，无法按消息回溯
        System.out.println("messageId = " + resp.messageId());
        // requestId 就是本次调用的 traceId，可用于查服务端日志
        System.out.println("requestId = " + resp.requestId());
        System.out.println("content   = " + resp.content());

        // usage 可能为 null：上游没给 done 帧时不会有 token 统计
        Usage usage = resp.usage();
        if (usage == null) {
            System.out.println("usage     = (上游未返回)");
        } else {
            System.out.println("tokens    = prompt " + usage.promptTokens()
                    + " / completion " + usage.completionTokens()
                    + " / total " + usage.totalTokens()
                    + "，首字 " + usage.ttftMs() + "ms，总耗时 " + usage.durationMs() + "ms");
        }

        // references 为空是正常结果：取决于 Agent 是否绑定知识库
        if (resp.references() == null || resp.references().isEmpty()) {
            System.out.println("references = (空 —— Agent 未绑定知识库时正常)");
        } else {
            System.out.println("references:");
            for (Reference r : resp.references()) {
                System.out.println("  [" + r.index() + "] " + r.docName()
                        + "  chunk=" + r.chunkId() + "  score=" + r.score());
            }
        }

        if (resp.toolCalls() == null || resp.toolCalls().isEmpty()) {
            System.out.println("toolCalls  = (空)");
        } else {
            System.out.println("toolCalls:");
            for (ToolCall t : resp.toolCalls()) {
                System.out.println("  " + t.toolName()
                        + "  status=" + t.status()
                        + "  " + t.durationMs() + "ms"
                        + "  -> " + t.resultPreview());
            }
        }
    }

    private SyncRunExample() {
    }
}
