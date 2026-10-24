package com.minicoze.server.knowledge.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.model.BusinessException;
import com.minicoze.server.knowledge.service.Embedder;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/**
 * 仅 local/dev 联调兜底：用环境变量直连 OpenAI 兼容 /embeddings。
 *
 * <p>开关（默认 false）：{@code minicoze.embedding.allow-env-fallback}，
 * 兼容 review/13 写的 {@code app.embedding.allow-env-fallback}（后者作为兜底别名）。
 *
 * <p>🔴 prod/test 下即使误开也启动失败（fail-fast），绝不允许线上静默降级到 ENV；
 * 开关关闭时走本实现一律 40000（知识库未绑定 Embedding 模型），不静默兜底。
 * 启用时 knowledge_base.embedding_dim 仍以建库时冻结值为准。
 */
@Component
public class EnvEmbedder implements Embedder {

    private static final Logger log = LoggerFactory.getLogger(EnvEmbedder.class);

    private final RestClient client;
    private final String model;
    private final String apiKey;
    private final int batchSize;
    private final int dim;
    private final boolean allowEnvFallback;

    public EnvEmbedder(@Qualifier("modelRestClient") RestClient modelRestClient,
                       @Value("${minicoze.app-env:dev}") String appEnv,
                       @Value("${minicoze.embedding.allow-env-fallback:${app.embedding.allow-env-fallback:false}}") boolean allowEnvFallback,
                       @Value("${minicoze.embedding.base-url:${app.embedding.base-url:}}") String baseUrl,
                       @Value("${minicoze.embedding.api-key:${app.embedding.api-key:}}") String apiKey,
                       @Value("${minicoze.embedding.model:${app.embedding.model:}}") String model,
                       @Value("${minicoze.embedding.batch-size:${app.embedding.batch-size:32}}") int batchSize,
                       @Value("${minicoze.embedding.dim:${app.embedding.dim:1024}}") int dim) {
        if ("prod".equalsIgnoreCase(appEnv) || "test".equalsIgnoreCase(appEnv)) {
            if (allowEnvFallback) {
                throw new IllegalStateException(
                        "prod/test 禁止开启 embedding allow-env-fallback，Embedding 必须走模型管理委托");
            }
        } else if (allowEnvFallback && (baseUrl.isBlank() || apiKey.isBlank() || model.isBlank())) {
            log.warn("[knowledge] allow-env-fallback=true 但 EMBEDDING_BASE_URL/API_KEY/MODEL 未配齐，"
                    + "向量化将拒绝执行");
        }
        this.allowEnvFallback = allowEnvFallback;
        // 复用模型管理客户端的 requestFactory（带 connect/read timeout）与连接池：
        // 自建 RestClient 若不给 requestFactory，上游挂起会无限阻塞索引线程；
        // 自建又会多出一个 JDK HttpClient 连接池，故一律 mutate 复用。
        // base-url 必须换成 ENV 上游：模型管理客户端指向的是基础D 的 /api。
        // ⚠️ 耦合说明：ENV 兜底路径的超时沿用模型管理客户端的配置
        // （minicoze.model-service.connect-timeout-ms / read-timeout-ms），本轮不新增独立配置键。
        this.client = modelRestClient.mutate()
                .baseUrl(baseUrl.isBlank() ? "http://localhost" : baseUrl)
                .build();
        this.model = model;
        this.apiKey = apiKey;
        this.batchSize = batchSize <= 0 ? 32 : batchSize;
        this.dim = dim;
    }

    @Override
    public String name() {
        return "env";
    }

    /** ENV 兜底是否开启（建库时决定是否允许不传 embeddingModelId） */
    public boolean isEnabled() {
        return allowEnvFallback;
    }

    /** ENV 兜底建库时冻结进 knowledge_base.embedding_model 的模型名 */
    public String modelName() {
        return model;
    }

    /** ENV 兜底建库时冻结进 knowledge_base.embedding_dim 的维度 */
    public int dimensions() {
        return dim;
    }

    @Override
    public List<float[]> embed(Long modelConfigId, int expectedDim, List<String> texts) {
        if (!allowEnvFallback) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "知识库未绑定 Embedding 模型，且 ENV 兜底未开启，无法向量化");
        }
        if (texts == null || texts.isEmpty()) {
            return List.of();
        }
        List<float[]> result = new ArrayList<>(texts.size());
        for (int from = 0; from < texts.size(); from += batchSize) {
            List<String> batch = texts.subList(from, Math.min(from + batchSize, texts.size()));
            List<float[]> vectors = callWithOneRetry(batch);
            if (vectors.size() != batch.size()) {
                throw new BusinessException(ErrorCode.UPSTREAM_ERROR, "ENV Embedding 返回条数与请求不一致");
            }
            for (float[] vector : vectors) {
                if (vector.length != expectedDim) {
                    throw new BusinessException(ErrorCode.VECTOR_DIM_MISMATCH,
                            "embedding dim mismatch: expect " + expectedDim + " got " + vector.length);
                }
                result.add(vector);
            }
        }
        return result;
    }

    private List<float[]> callWithOneRetry(List<String> batch) {
        try {
            return call(batch);
        } catch (RetryableUpstreamException e) {
            // 只重试上游临时故障（超时/限流/5xx）；403/400/404 重试无意义
            try {
                Thread.sleep(500L);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                throw e;
            }
            return call(batch);
        }
    }

    private List<float[]> call(List<String> batch) {
        if (model.isBlank() || apiKey.isBlank()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "ENV Embedding 未配置，请设置 EMBEDDING_BASE_URL/API_KEY/MODEL 或关闭 allow-env-fallback");
        }
        JsonNode root;
        try {
            root = client.post()
                    .uri("/embeddings")
                    .header("Authorization", "Bearer " + apiKey)
                    .body(Map.of("model", model, "input", batch))
                    .retrieve()
                    .body(JsonNode.class);
        } catch (RestClientResponseException e) {
            throw envHttpFailure(e.getStatusCode().value());
        } catch (ResourceAccessException e) {
            throw new RetryableUpstreamException("ENV Embedding 调用超时或不可达");
        }
        if (root == null) {
            throw new RetryableUpstreamException("ENV Embedding 返回为空");
        }
        JsonNode data = root.path("data");
        List<float[]> vectors = new ArrayList<>();
        if (data.isArray()) {
            for (JsonNode item : data) {
                JsonNode embedding = item.path("embedding");
                float[] vector = new float[embedding.size()];
                for (int i = 0; i < embedding.size(); i++) {
                    vector[i] = (float) embedding.get(i).asDouble();
                }
                vectors.add(vector);
            }
        }
        return vectors;
    }

    /**
     * ENV 直连上游的失败翻译：语义与「委托路径」不同，不能沿用委托端文案。
     *
     * <p>ENV 走的是 OpenAI 兼容的 {@code /embeddings}，404 是「上游地址或模型名配错」，
     * 而委托路径的 404 是「Embedding 委托接口不存在」——两者混用会把排查方向带偏。
     *
     * <p>可重试口径与全局一致：只有 429/5xx 可重试，403/400/404 一律不可重试。
     */
    static BusinessException envHttpFailure(int status) {
        if (status == 401) {
            return new BusinessException(ErrorCode.API_KEY_INVALID,
                    "ENV embedding 鉴权失败（HTTP 401）：请检查 EMBEDDING_API_KEY");
        }
        if (status == 403) {
            return new BusinessException(ErrorCode.UPSTREAM_ERROR,
                    "ENV embedding 上游拒绝访问（HTTP 403）");
        }
        if (status == 404) {
            return new BusinessException(ErrorCode.UPSTREAM_ERROR,
                    "ENV embedding 上游返回 404：上游地址或模型名配置有误");
        }
        if (status == 429 || status >= 500) {
            return new RetryableUpstreamException("ENV embedding 上游不可用（HTTP " + status + "）");
        }
        return new BusinessException(ErrorCode.UPSTREAM_ERROR,
                "ENV embedding 上游返回失败（HTTP " + status + "）");
    }
}