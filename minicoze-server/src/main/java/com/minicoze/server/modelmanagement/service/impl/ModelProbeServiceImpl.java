package com.minicoze.server.modelmanagement.service.impl;

import java.io.InterruptedIOException;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.http.HttpTimeoutException;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import com.fasterxml.jackson.databind.JsonNode;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.constant.TraceConstants;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.common.http.OpenAiEndpoints;
import com.minicoze.server.config.ModelProperties;
import com.minicoze.server.modelmanagement.entity.ModelConfigEntity;
import com.minicoze.server.modelmanagement.entity.ModelProviderEntity;
import com.minicoze.server.modelmanagement.mapper.ModelConfigMapper;
import com.minicoze.server.modelmanagement.mapper.ModelProviderMapper;
import com.minicoze.server.modelmanagement.service.ApiKeyCryptoService;
import com.minicoze.server.modelmanagement.service.ModelProbeService;
import com.minicoze.server.modelmanagement.vo.ModelProbeResultVO;
import com.minicoze.server.security.TraceIdContext;

/**
 * 探活实现：解密 Key → 发一次最小请求 → 归一成 {@code ok + reason}。
 *
 * <p><b>与执行面（ModelGatewayService）的区别</b>：
 * 执行面是"业务调用"，失败要抛异常、要区分 40401/44007/50201；
 * 探活是"诊断动作"，失败是<b>结论</b>，不抛异常，方便前端一格展示。
 *
 * <p><b>安全</b>：上游响应体一律丢弃（401 的 body 可能回显 Key 片段）；
 * 日志只打 modelConfigId / reason / latency。
 */
@Service
public class ModelProbeServiceImpl implements ModelProbeService {

    private static final Logger log = LoggerFactory.getLogger(ModelProbeServiceImpl.class);

    private static final String TYPE_EMBEDDING = "embedding";
    private static final String TYPE_VIDEO = "video";
    private static final String TYPE_RERANK = "rerank";
    /** 服务商协议：anthropic = Anthropic Messages，其余一律按 OpenAI 兼容处理 */
    private static final String PROTOCOL_ANTHROPIC = "anthropic";
    /** Anthropic 要求显式版本头，2023-06-01 是当前稳定版本 */
    private static final String ANTHROPIC_VERSION = "2023-06-01";
    private static final String PROBE_INPUT = "ping";

    private static final String REASON_OK = "OK";
    private static final String REASON_MODEL_DISABLED = "MODEL_DISABLED";
    private static final String REASON_PROVIDER_DISABLED = "PROVIDER_DISABLED";
    private static final String REASON_BAD_RESPONSE = "BAD_RESPONSE";
    private static final String REASON_UNAUTHORIZED = "UNAUTHORIZED";
    private static final String REASON_MODEL_NOT_FOUND = "MODEL_NOT_FOUND";
    private static final String REASON_RATE_LIMITED = "RATE_LIMITED";
    private static final String REASON_UPSTREAM_ERROR = "UPSTREAM_ERROR";
    private static final String REASON_TIMEOUT = "TIMEOUT";
    private static final String REASON_UNREACHABLE = "UNREACHABLE";
    private static final String REASON_KEY_UNREADABLE = "KEY_UNREADABLE";
    /** 该类型没有可用的同步探活端点（目前只有 video）：结论是"不支持"，不是"连不上" */
    private static final String REASON_UNSUPPORTED = "UNSUPPORTED";

    private final ModelConfigMapper modelConfigMapper;
    private final ModelProviderMapper modelProviderMapper;
    private final ApiKeyCryptoService apiKeyCryptoService;
    private final ModelProperties properties;
    private final RestClient probeClient;

    /** 频控：单实例内存（多实例各限一次，可接受；要严格得换 Redis） */
    private final Map<Long, Long> lastProbeAt = new ConcurrentHashMap<>();

    public ModelProbeServiceImpl(ModelConfigMapper modelConfigMapper,
                                 ModelProviderMapper modelProviderMapper,
                                 ApiKeyCryptoService apiKeyCryptoService,
                                 ModelProperties properties,
                                 @Qualifier("modelProbeRestClient") RestClient probeClient) {
        this.modelConfigMapper = modelConfigMapper;
        this.modelProviderMapper = modelProviderMapper;
        this.apiKeyCryptoService = apiKeyCryptoService;
        this.properties = properties;
        this.probeClient = probeClient;
    }

    @Override
    public ModelProbeResultVO probe(Long modelConfigId, Long userId) {
        ModelConfigEntity config = requireAlive(modelConfigId);
        assertOwner(config, userId);
        return doProbe(config);
    }

    @Override
    public ModelProbeResultVO probeForInternal(Long modelConfigId) {
        // 跳过 owner 校验：调用方是受控的同进程模块，不是终端用户
        return doProbe(requireAlive(modelConfigId));
    }

    // ------------------------------------------------------------------
    // 主流程
    // ------------------------------------------------------------------

    private ModelProbeResultVO doProbe(ModelConfigEntity config) {
        Long modelConfigId = config.getId();
        assertWithinRateLimit(modelConfigId);

        ModelProviderEntity provider = modelProviderMapper.selectAliveByCode(config.getProviderCode());
        if (provider == null) {
            return build(config, null, false, REASON_UNREACHABLE,
                    "所属服务商不存在，无法解析上游地址", 0L, null);
        }
        if (TYPE_EMBEDDING.equals(config.getModelType())
                && (config.getEmbeddingDim() == null || config.getEmbeddingDim() <= 0)) {
            return build(config, provider, false, REASON_BAD_RESPONSE,
                    "模型未配置向量维度，无法探活", 0L, null);
        }
        // 视频生成走异步任务接口（火山方舟 /contents/generations/tasks：先提交任务再轮询），
        // 没有可用的同步探活端点。这里直接给结论，既比让前端看到 404 清楚，
        // 也避免把视频模型 ID 打到 /chat/completions 上白烧一次配额。
        if (TYPE_VIDEO.equals(config.getModelType())) {
            return build(config, provider, false, REASON_UNSUPPORTED,
                    "视频生成走异步任务接口，暂不支持一键探活", 0L, null);
        }

        // 重排模型走 {baseUrl}/rerank（Jina / Cohere / 硅基流动等 OpenAI 兼容约定），
        // 各厂商请求字段不一致（top_n / top_k），没有统一的同步探活口径。
        // 先给「不支持」结论，避免把 rerank 模型 ID 打到 /chat/completions 上白烧一次配额。
        if (TYPE_RERANK.equals(config.getModelType())) {
            return build(config, provider, false, REASON_UNSUPPORTED,
                    "重排模型入口为 /rerank，各厂商字段不一致，暂不支持一键探活", 0L, null);
        }

        // Anthropic 协议没有 embeddings 接口（向量化得走 Voyage 之类），
        // 这种组合探活一定失败，直接给结论，省一次必然 404 的上游调用
        boolean anthropic = PROTOCOL_ANTHROPIC.equalsIgnoreCase(provider.getProtocol());
        if (anthropic && TYPE_EMBEDDING.equals(config.getModelType())) {
            return build(config, provider, false, REASON_UNSUPPORTED,
                    "Anthropic 协议不提供向量化接口，Embedding 模型请改用 OpenAI 兼容服务商", 0L, null);
        }

        String apiKey;
        try {
            apiKey = apiKeyCryptoService.decrypt(config.getApiKeyCipher(), config.getApiKeyIv());
        } catch (BusinessException ex) {
            // 换过主密钥 / 密文损坏：是配置问题，不是上游问题，也不该 500
            return build(config, provider, false, REASON_KEY_UNREADABLE,
                    "API Key 无法解密，请重置 Key", 0L, null);
        }

        String baseUrl = resolveBaseUrl(config, provider);
        long startedAt = System.currentTimeMillis();
        try {
            JsonNode body;
            Outcome outcome;
            if (TYPE_EMBEDDING.equals(config.getModelType())) {
                body = callEmbeddings(baseUrl, apiKey, config);
                outcome = validateEmbedding(body, config);
            } else if (anthropic) {
                body = callAnthropic(baseUrl, apiKey, config);
                outcome = validateAnthropicChat(body);
            } else {
                body = callChat(baseUrl, apiKey, config);
                outcome = validateChat(body);
            }
            long latency = System.currentTimeMillis() - startedAt;
            log.info("[model-probe] id={} type={} ok={} reason={} latency={}ms",
                    modelConfigId, config.getModelType(), outcome.ok(), outcome.reason(), latency);
            return build(config, provider, outcome.ok(), outcome.reason(),
                    outcome.message(), latency, 200);
        } catch (RestClientResponseException ex) {
            // 🔴 绝不读取 / 记录 ex.getResponseBodyAsString()：上游 401 可能回显 Key
            long latency = System.currentTimeMillis() - startedAt;
            Outcome outcome = byUpstreamStatus(ex.getStatusCode().value());
            log.info("[model-probe] id={} status={} reason={} latency={}ms",
                    modelConfigId, ex.getStatusCode().value(), outcome.reason(), latency);
            return build(config, provider, false, outcome.reason(),
                    outcome.message(), latency, ex.getStatusCode().value());
        } catch (ResourceAccessException ex) {
            long latency = System.currentTimeMillis() - startedAt;
            boolean timeout = isTimeout(ex);
            String reason = timeout ? REASON_TIMEOUT : REASON_UNREACHABLE;
            log.info("[model-probe] id={} reason={} latency={}ms cause={}",
                    modelConfigId, reason, latency, ex.getClass().getSimpleName());
            return build(config, provider, false, reason,
                    timeout ? "连接上游超时（>" + properties.getProbe().getReadTimeoutMs() + "ms）"
                            : "无法连接上游地址", latency, null);
        }
    }

    // ------------------------------------------------------------------
    // 调用上游（最小请求）
    // ------------------------------------------------------------------

    private JsonNode callChat(String baseUrl, String apiKey, ModelConfigEntity config) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", config.getModelName());
        body.put("messages", List.of(Map.of("role", "user", "content", PROBE_INPUT)));
        body.put("max_tokens", 1);
        body.put("stream", false);
        return post(baseUrl + "/chat/completions", apiKey, body);
    }

    /**
     * Anthropic Messages 探活：与 OpenAI 兼容协议是两套东西。
     * - 路径 {@code /messages}（baseUrl 需含版本段，如 https://api.anthropic.com/v1）
     * - 鉴权用 {@code x-api-key}，不是 Authorization: Bearer
     * - 必须带 {@code anthropic-version}；{@code max_tokens} 也是必填
     */
    private JsonNode callAnthropic(String baseUrl, String apiKey, ModelConfigEntity config) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", config.getModelName());
        body.put("max_tokens", 1);
        body.put("messages", List.of(Map.of("role", "user", "content", PROBE_INPUT)));
        return postAnthropic(baseUrl + "/messages", apiKey, body);
    }

    private JsonNode callEmbeddings(String baseUrl, String apiKey, ModelConfigEntity config) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", config.getModelName());
        body.put("input", List.of(PROBE_INPUT));
        // 刻意不传 dimensions。
        // 原实现按「业务规则 9」强制传，但各服务商支持度不一致：
        // siliconflow 的 /v1/embeddings 收到 dimensions 直接返回 400（code 20015），
        // 导致这类服务商的探活永远失败。
        // 「维度漂移」的担忧改由 validateEmbedding 校验返回向量的实际长度来解决 ——
        // 那是校验事实，不依赖上游听话。
        return post(OpenAiEndpoints.embeddingsUri(baseUrl), apiKey, body);
    }

    private JsonNode post(String url, String apiKey, Map<String, Object> body) {
        RestClient.RequestBodySpec spec = probeClient.post()
                .uri(URI.create(url))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey)
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON);
        String traceId = TraceIdContext.get();
        if (traceId != null && !traceId.isBlank()) {
            spec = spec.header(TraceConstants.HEADER, traceId);
        }
        return spec.body(body).retrieve().body(JsonNode.class);
    }

    // ------------------------------------------------------------------
    // 结果判定
    // ------------------------------------------------------------------

    private JsonNode postAnthropic(String url, String apiKey, Map<String, Object> body) {
        RestClient.RequestBodySpec spec = probeClient.post()
                .uri(URI.create(url))
                .header("x-api-key", apiKey)
                .header("anthropic-version", ANTHROPIC_VERSION)
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON);
        String traceId = TraceIdContext.get();
        if (traceId != null && !traceId.isBlank()) {
            spec = spec.header(TraceConstants.HEADER, traceId);
        }
        return spec.body(body).retrieve().body(JsonNode.class);
    }

    private static Outcome validateChat(JsonNode body) {
        if (body == null) {
            return Outcome.fail(REASON_BAD_RESPONSE, "上游返回为空");
        }
        JsonNode choices = body.path("choices");
        if (!choices.isArray() || choices.isEmpty()) {
            return Outcome.fail(REASON_BAD_RESPONSE, "上游响应缺少 choices");
        }
        return Outcome.success();
    }

    /** Anthropic 的响应结构是 {@code content[]}（可能有 thinking / text 多个块），没有 choices */
    private static Outcome validateAnthropicChat(JsonNode body) {
        if (body == null) {
            return Outcome.fail(REASON_BAD_RESPONSE, "上游返回为空");
        }
        JsonNode content = body.path("content");
        if (!content.isArray() || content.isEmpty()) {
            return Outcome.fail(REASON_BAD_RESPONSE, "上游响应缺少 content");
        }
        return Outcome.success();
    }

    private static Outcome validateEmbedding(JsonNode body, ModelConfigEntity config) {
        if (body == null) {
            return Outcome.fail(REASON_BAD_RESPONSE, "上游返回为空");
        }
        JsonNode data = body.path("data");
        if (!data.isArray() || data.isEmpty()) {
            return Outcome.fail(REASON_BAD_RESPONSE, "上游响应缺少 data");
        }
        JsonNode vector = data.get(0).path("embedding");
        if (!vector.isArray() || vector.isEmpty()) {
            return Outcome.fail(REASON_BAD_RESPONSE, "上游响应缺少 embedding 向量");
        }
        int expected = config.getEmbeddingDim() == null ? 0 : config.getEmbeddingDim();
        if (expected > 0 && vector.size() != expected) {
            // 顺带暴露「上游把维度改了」这个高危问题（RAG 侧索引会整体失效）
            return Outcome.fail(REASON_BAD_RESPONSE,
                    "上游返回维度 " + vector.size() + "，与配置 " + expected + " 不一致");
        }
        return Outcome.success();
    }

    private static Outcome byUpstreamStatus(int status) {
        return switch (status) {
            case 401, 403 -> Outcome.fail(REASON_UNAUTHORIZED,
                    "API Key 无效或已过期（上游 HTTP " + status + "）");
            case 404 -> Outcome.fail(REASON_MODEL_NOT_FOUND,
                    "上游不认识该模型标识（HTTP 404）");
            case 429 -> Outcome.fail(REASON_RATE_LIMITED,
                    "上游限流，请稍后重试（HTTP 429）");
            default -> Outcome.fail(REASON_UPSTREAM_ERROR,
                    "上游返回异常（HTTP " + status + "）");
        };
    }

    /** 超时判定：JDK HttpClient 抛 HttpTimeoutException，RestClient 会包一层 */
    private static boolean isTimeout(Throwable error) {
        Throwable current = error;
        while (current != null) {
            if (current instanceof HttpTimeoutException
                    || current instanceof SocketTimeoutException
                    || current instanceof InterruptedIOException) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    /**
     * 组装结果：连通性（ok）与可用性（reason）分开表达。
     * <p>{@code ok=true + reason=MODEL_DISABLED} 读作「Key 和地址都对，只是模型被停用了」。
     */
    private static ModelProbeResultVO build(ModelConfigEntity config, ModelProviderEntity provider,
                                            boolean ok, String reason, String message,
                                            long latencyMs, Integer httpStatus) {
        String finalReason = ok ? probeReasonOf(config, provider) : reason;
        String finalMessage = ok ? messageOf(finalReason) : message;
        return new ModelProbeResultVO(
                String.valueOf(config.getId()),
                config.getModelName(),
                config.getModelType(),
                ok,
                finalReason,
                finalMessage,
                latencyMs,
                httpStatus,
                ModelVoAssembler.ts(LocalDateTime.now()));
    }

    /** 探活专用：把「可用性判定」映射成探活的 reason，避免与 ModelUsabilityRules 漂移 */
    private static String probeReasonOf(ModelConfigEntity config, ModelProviderEntity provider) {
        ModelUsabilityRules.Unavailable state = ModelUsabilityRules.check(config, provider);
        return switch (state) {
            case NONE -> REASON_OK;
            case CONFIG_DISABLED -> REASON_MODEL_DISABLED;
            default -> REASON_PROVIDER_DISABLED;
        };
    }

    private static String messageOf(String reason) {
        return switch (reason) {
            case REASON_MODEL_DISABLED -> "连接正常，但模型已停用";
            case REASON_PROVIDER_DISABLED -> "连接正常，但所属服务商已停用";
            default -> "连接正常";
        };
    }

    // ------------------------------------------------------------------
    // 前置校验
    // ------------------------------------------------------------------

    private ModelConfigEntity requireAlive(Long modelConfigId) {
        ModelConfigEntity config = modelConfigMapper.selectAliveById(modelConfigId);
        if (config == null) {
            throw new BusinessException(ErrorCode.MODEL_CONFIG_NOT_FOUND);
        }
        return config;
    }

    private static void assertOwner(ModelConfigEntity config, Long userId) {
        if (config.getCreatedBy() != null && !config.getCreatedBy().equals(userId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权测试他人创建的模型配置");
        }
    }

    /**
     * 频控：同一模型 5 秒一次。
     * <p>用 {@code compute} 做原子"检查并占位"，避免并发点击时两个请求同时通过。
     */
    private void assertWithinRateLimit(Long modelConfigId) {
        long now = System.currentTimeMillis();
        long interval = properties.getProbe().getMinIntervalMs();
        long[] blockedUntil = {0L};
        lastProbeAt.compute(modelConfigId, (id, last) -> {
            if (last != null && now - last < interval) {
                blockedUntil[0] = last + interval;
                return last;
            }
            return now;
        });
        if (blockedUntil[0] > 0) {
            long seconds = Math.max(1, (blockedUntil[0] - now + 999) / 1000);
            throw new BusinessException(ErrorCode.RATE_LIMITED, "探活过于频繁，请 " + seconds + " 秒后再试");
        }
    }

    private static String resolveBaseUrl(ModelConfigEntity config, ModelProviderEntity provider) {
        String baseUrl = config.getBaseUrl();
        return (baseUrl == null || baseUrl.isBlank()) ? provider.getBaseUrl() : baseUrl;
    }

    /** 判定结果（不落库，仅本次返回） */
    private record Outcome(boolean ok, String reason, String message) {

        /** 工厂方法不能叫 ok()：会与 record 的访问器 ok() 签名冲突 */
        static Outcome success() {
            return new Outcome(true, REASON_OK, "连接正常");
        }

        static Outcome fail(String reason, String message) {
            return new Outcome(false, reason, message);
        }
    }
}
