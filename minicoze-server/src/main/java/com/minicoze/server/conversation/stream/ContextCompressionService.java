package com.minicoze.server.conversation.stream;

import java.util.ArrayList;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import com.minicoze.server.common.http.ChatEndpoints;
import com.minicoze.server.common.model.AgentRuntimeContext.AgentConfig;
import com.minicoze.server.conversation.service.TokenEstimator;

/**
 * 对话上下文压缩。
 *
 * 解决的真实问题：历史消息此前只有「按轮数 + 按字符」单向丢弃，丢掉的内容
 * 永久消失。用户在早期交代的关键约束（如「我在做医疗行业，回答要严谨」）到
 * 第 20 轮时被静默丢弃，模型开始答非所问，而用户完全不知道为什么。
 *
 * 压缩不是无条件执行——只有估算 token 超过阈值时才调一次模型做摘要，
 * 并把摘要与「压到第几条」一起返回，由调用方落库。
 *
 * 失败必须降级，绝不能抛。压缩本身是一次外部 LLM 调用，
 * 会超时、会报错。如果让它把整轮对话打断，用户会看到「压缩失败」这种
 * 与提问毫无关系的错误。失败时返回 {@link Result#unchanged}，
 * 调用方退回原有的直接截断行为——即压缩引入前的老路径。
 */
@Component
public class ContextCompressionService {

    private static final Logger log = LoggerFactory.getLogger(ContextCompressionService.class);

    /**
     * 摘要输出的 token 上限。
     *
     * 提取成常量是因为两套协议对它的要求不同：Anthropic 必填、OpenAI 可选，
     * 但两边都应该用同一个值 —— 摘要长度这件事本身与协议无关。
     */
    private static final int SUMMARY_MAX_TOKENS = 512;

    /**
     * 摘要提示词。
     *
     * 刻意要求「保留用户明确交代的约束与偏好」：这正是截断方案丢失的东西。
     * 不要求它保留具体数字/文件名——那类内容靠近期原文（keepRecentTurns）保证，
     * 压进摘要反而容易记错，比丢失更危险。
     */
    private static final String SUMMARY_PROMPT = """
            你是一个对话摘要器。把下面这段对话压缩成一段客观的摘要。

            要求：
            1. 保留用户明确交代过的身份、背景、约束与偏好（例如行业、专业要求、格式要求）
            2. 保留双方已达成的结论与待办
            3. 不要编造对话中不存在的内容
            4. 不要保留具体数字、文件路径、代码片段——这些容易记错，后续有原文可查
            5. 用第三人称陈述，控制在 200 字以内

            只输出摘要正文，不要任何前缀、标题或解释。
            """;

    private final int thresholdTokens;
    private final int keepRecentTurns;
    private final int timeoutMs;
    private final boolean enabled;

    public ContextCompressionService(
            @Value("${minicoze.context.compression.threshold-tokens:12000}") int thresholdTokens,
            @Value("${minicoze.context.compression.keep-recent-turns:5}") int keepRecentTurns,
            @Value("${minicoze.context.compression.timeout-ms:8000}") int timeoutMs,
            @Value("${minicoze.context.compression.enabled:true}") boolean enabled) {
        this.thresholdTokens = thresholdTokens;
        this.keepRecentTurns = keepRecentTurns;
        this.timeoutMs = timeoutMs;
        this.enabled = enabled;
    }

    /**
     * 压缩结果。
     *
     * @param summary   摘要正文；为空表示本次没有压缩
     * @param keepFrom  保留原文的起始下标（对入参 history 而言）；-1 表示不裁剪
     * @param compressed 是否真的压缩了。false 时调用方应走原路径
     */
    public record Result(String summary, int keepFrom, boolean compressed) {

        /** 未压缩（未达阈值、开关关闭、或压缩失败降级） */
        public static Result unchanged() {
            return new Result(null, -1, false);
        }
    }

    /**
     * 判断是否需要压缩，并在需要时生成摘要。
     *
     * @param history     历史消息（按时间正序，最后一条最新）
     * @param existing   会话上已有的摘要；不为空时本次直接沿用，不再重复调用模型
     * @param config      本轮 Agent 配置（提供 baseUrl / apiKey / modelName）
     * @param traceId     仅用于日志
     * @return 压缩结果；任何失败都返回 {@link Result#unchanged()}，绝不抛异常
     */
    public Result maybeCompress(List<String> history, String existing,
                                AgentConfig config, String traceId) {
        if (!enabled) {
            return Result.unchanged();
        }
        if (history == null || history.isEmpty()) {
            return Result.unchanged();
        }

        // 已有摘要：沿用，并把「摘要 + 未压缩部分」作为新的输入来源。
        // 不滚动重压摘要本身——摘要重压会逐版本漂移，越压越失真。
        if (existing != null && !existing.isBlank()) {
            return Result.unchanged();
        }

        int estimated = TokenEstimator.estimateMessages(history);
        if (estimated <= thresholdTokens) {
            return Result.unchanged();
        }

        // 保留最近 N 轮原文（1 轮 ≈ 2 条消息）
        int keepCount = Math.max(keepRecentTurns * 2, 2);
        if (history.size() <= keepCount) {
            // 只有很少几条但单条极长：压缩帮不上忙，交给原路径的字符预算处理
            log.info("[compress] 历史条数 {} 不足以裁剪，跳过压缩 traceId={}", history.size(), traceId);
            return Result.unchanged();
        }
        int keepFrom = history.size() - keepCount;

        List<String> toCompress = history.subList(0, keepFrom);
        String summary = callModel(toCompress, config, traceId);
        if (summary == null || summary.isBlank()) {
            return Result.unchanged();
        }

        log.info("[compress] 上下文已压缩 traceId={} 原消息={} 压={} 保留原文={} 估算token={} 摘要长度={}",
                traceId, history.size(), keepFrom, keepCount, estimated, summary.length());
        return new Result(summary, keepFrom, true);
    }

    /**
     * 调模型生成摘要。
     *
     * 每次新建 RestClient 而不做 Bean：baseUrl / apiKey 是**按 Agent 动态**
     * 的，不同 Agent 挂不同服务商，固定的单例客户端只能服一家。
     * 创建成本主要在建连接池，而压缩本就低频（达到阈值才触发）。
     *
     * @return 摘要正文；失败返回 null（由调用方降级）
     */
    private String callModel(List<String> messages, AgentConfig config, String traceId) {
        if (config == null || config.baseUrl() == null || config.baseUrl().isBlank()
                || config.apiKey() == null || config.apiKey().isBlank()
                || config.modelName() == null || config.modelName().isBlank()) {
            log.warn("[compress] Agent 缺少模型凭据，无法压缩，退回截断 traceId={}", traceId);
            return null;
        }

        try {
            RestClient client = buildClient();
            String protocol = config.protocol();
            String uri = ChatEndpoints.chatUri(config.baseUrl(), protocol);
            String joined = String.join("\n\n---\n\n", messages);

            var body = new java.util.LinkedHashMap<String, Object>();
            body.put("model", config.modelName());
            if (ChatEndpoints.isAnthropic(protocol)) {
                /*
                  Anthropic 与 OpenAI 的请求体有两处结构差异：
                  - system 是顶层字段，混在 messages 里会被当成普通对话轮次，
                    摘要指令形同虚设
                  - max_tokens 是必填（OpenAI 可选）
                  另外必须显式关 thinking：开着的话响应会带 thinking 块，
                  这里的 extractContent 只取 text 块不受影响，但会平白多花钱
                  并拖慢压缩（压缩是低频但整轮对话要等它）。
                */
                body.put("system", SUMMARY_PROMPT);
                body.put("messages", List.of(
                        java.util.Map.of("role", "user", "content", joined)));
                body.put("thinking", java.util.Map.of("type", "disabled"));
            } else {
                body.put("messages", List.of(
                        java.util.Map.of("role", "system", "content", SUMMARY_PROMPT),
                        java.util.Map.of("role", "user", "content", joined)));
            }
            // 温度给 0：摘要是事实归纳，不需要创造性（0 在两家协议的合法区间内）
            body.put("temperature", 0);
            body.put("max_tokens", SUMMARY_MAX_TOKENS);

            RestClient.RequestBodySpec spec = client.post()
                    .uri(uri)
                    .header(ChatEndpoints.apiKeyHeaderName(protocol),
                            ChatEndpoints.apiKeyHeaderValue(config.apiKey(), protocol))
                    .contentType(MediaType.APPLICATION_JSON);
            if (ChatEndpoints.isAnthropic(protocol)) {
                // anthropic-version 必填，缺了上游拒绝
                spec = spec.header("anthropic-version", ChatEndpoints.ANTHROPIC_VERSION);
            }

            @SuppressWarnings("unchecked")
            var response = spec
                    .body(body)
                    .retrieve()
                    .body(java.util.Map.class);

            return extractContent(response, protocol, traceId);
        } catch (Exception ex) {
            // 必须吞掉：压缩失败不能打断对话。调用方会降级为直接截断
            log.warn("[compress] 压缩调用失败，退回截断 traceId={} reason={}", traceId, ex.toString());
            return null;
        }
    }

    /**
     * 取响应正文。
     *
     * 两套协议的结构完全不同：
     * - OpenAI：choices[0].message.content 是字符串
     * - Anthropic：content 是块数组，要挑 type=="text" 的块拼接；
     *   第一块通常是 thinking（若开了思维链），直接取 content[0] 会拿到思考内容
     */
    @SuppressWarnings("unchecked")
    private String extractContent(java.util.Map<?, ?> response, String protocol, String traceId) {
        if (response == null) {
            return null;
        }
        if (ChatEndpoints.isAnthropic(protocol)) {
            return extractAnthropicContent(response, traceId);
        }
        Object choices = response.get("choices");
        if (!(choices instanceof List<?> list) || list.isEmpty()) {
            log.warn("[compress] 响应缺少 choices traceId={}", traceId);
            return null;
        }
        Object first = list.get(0);
        if (!(first instanceof java.util.Map<?, ?> choice)) {
            return null;
        }
        Object message = choice.get("message");
        if (!(message instanceof java.util.Map<?, ?> msg)) {
            return null;
        }
        Object content = msg.get("content");
        return content == null ? null : String.valueOf(content);
    }

    /** 从 Anthropic 的 content 块数组里挑 text 块拼接 */
    private String extractAnthropicContent(java.util.Map<?, ?> response, String traceId) {
        Object blocks = response.get("content");
        if (!(blocks instanceof List<?> list)) {
            log.warn("[compress] Anthropic 响应缺少 content 数组 traceId={}", traceId);
            return null;
        }
        StringBuilder text = new StringBuilder();
        for (Object block : list) {
            if (!(block instanceof java.util.Map<?, ?> map)) {
                continue;
            }
            if ("text".equals(map.get("type"))) {
                Object value = map.get("text");
                if (value != null) {
                    text.append(value);
                }
            }
        }
        return text.length() == 0 ? null : text.toString();
    }

    /**
     * 建 HTTP 客户端。
     *
     * 包可见而非 private，供测试覆写注入 MockRestServiceServer —— 协议分支
     * （端点/鉴权头/请求体）只有真的拦到请求才能验，纯降级测试测不出来。
     */
    RestClient buildClient() {
        java.net.http.HttpClient jdk = java.net.http.HttpClient.newBuilder()
                .connectTimeout(java.time.Duration.ofMillis(3000))
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(jdk);
        factory.setReadTimeout(java.time.Duration.ofMillis(timeoutMs));
        return RestClient.builder().requestFactory(factory).build();
    }

    /**
     * 检索引用去重 + 按分数截断。
     *
     * 为什么必须有这一步：实测检索引用才是上下文的主要消耗者——
     * 34 条引用对应 16593 promptTokens，单条约 500 token；10 条就能吃掉上万。
     * 只压历史不压引用，这类会话照样爆。
     *
     * 去重按 chunkId（同一块可能被不同 query 重复召回），保留分值最高的一条。
     *
     * @param chunks 原始引用，每项需含 id 与 content
     * @return 去重、截断后的列表
     */
    public List<String> dedupeAndTrimReferences(List<ReferenceChunk> chunks, int budgetTokens) {
        if (chunks == null || chunks.isEmpty()) {
            return List.of();
        }

        // 去重：同 chunkId 保留分数最高的
        var best = new java.util.LinkedHashMap<String, ReferenceChunk>();
        for (ReferenceChunk c : chunks) {
            String key = c.id() == null ? c.content() : c.id();
            ReferenceChunk prev = best.get(key);
            if (prev == null || c.score() > prev.score()) {
                best.put(key, c);
            }
        }

        // 按分数降序累加，超预算即停
        List<ReferenceChunk> sorted = new ArrayList<>(best.values());
        sorted.sort((a, b) -> Double.compare(b.score(), a.score()));

        List<String> kept = new ArrayList<>();
        int used = 0;
        int dropped = 0;
        for (ReferenceChunk c : sorted) {
            int cost = TokenEstimator.estimateReference(c.content());
            if (used + cost > budgetTokens) {
                dropped += sorted.size() - kept.size();
                break;
            }
            used += cost;
            kept.add(c.content());
        }

        if (dropped > 0 || best.size() < chunks.size()) {
            log.info("[compress] 引用裁剪 原={} 去重后={} 保留={} 丢弃={} 估算token={}",
                    chunks.size(), best.size(), kept.size(), dropped, used);
        }
        return kept;
    }

    /** 检索引用的一块。id 用于去重，score 用于排序截断。 */
    public record ReferenceChunk(String id, String content, double score) {
    }
}
