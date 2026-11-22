package com.minicoze.server.knowledge.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.knowledge.service.Embedder;
import com.minicoze.server.knowledge.service.EmbeddingCredentialProvider;
import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/**
 * 一期正式实现：直连模型服务商取向量。
 *
 * 凭据来自模型管理（基础 D）注入的 {@link EmbeddingCredentialProvider}：
 * 传 modelConfigId，对方返回 (apiKey, baseUrl, modelName)，本类按 OpenAI 兼容协议
 * 直连 —— {@code POST {baseUrl}/embeddings}，{@code Authorization: Bearer {apiKey}}，
 * body {@code {"model": ..., "input": [...]}}，响应 {@code data[].embedding}。
 *
 * 职责：分批（每批不超过 {@link EmbeddingBatchLimit#MAX_INPUTS_PER_REQUEST} 条）、
 * 指数退避重试（仅可重试类失败）、维度校验（≠ 冻结维度 → 44003）。
 * 日志只记 modelConfigId / 批次数 / 字符数，禁止记向量内容与 Key。
 */
@Component
public class DirectEmbedder implements Embedder {

    private static final Logger log = LoggerFactory.getLogger(DirectEmbedder.class);

    private static final long[] RETRY_BACKOFF_MS = {500L, 2000L};

    /** 错误文案里的通道名与 Key 出处 */
    private static final String CHANNEL = "Embedding 直连";
    private static final String KEY_HINT = "模型管理下发的 apiKey";

    private final ObjectProvider<EmbeddingCredentialProvider> credentialProvider;
    private final RestClient embeddingRestClient;

    /**
     * 配置的批大小，只作「想用多大」的意图表达。
     *
     * 实际生效值还要再过一道 {@link EmbeddingBatchLimit} 闸门：
     * 服务商对单次 input 条数有上限（DashScope 是 10 条），超了就是 HTTP 400，
     * 而 400 不可重试 —— 整批判失败会把整篇文档判成 FAILED。
     */
    @Value("${minicoze.knowledge.embed-batch-size:32}")
    private int batchSize;

    public DirectEmbedder(ObjectProvider<EmbeddingCredentialProvider> credentialProvider,
                          RestClient embeddingRestClient) {
        this.credentialProvider = credentialProvider;
        this.embeddingRestClient = embeddingRestClient;
    }

    @Override
    public String name() {
        return "direct";
    }

    @Override
    public List<float[]> embed(Long modelConfigId, int expectedDim, List<String> texts) {
        if (modelConfigId == null) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "知识库未绑定 Embedding 模型，请重建知识库后再入库");
        }
        if (texts == null || texts.isEmpty()) {
            return List.of();
        }
        EmbeddingCredentialProvider.EmbeddingCredential credential = resolveCredential(modelConfigId);
        int size = EmbeddingBatchLimit.effectiveBatchSize(batchSize);
        List<float[]> result = new ArrayList<>(texts.size());
        for (int from = 0; from < texts.size(); from += size) {
            List<String> batch = texts.subList(from, Math.min(from + size, texts.size()));
            List<float[]> vectors = embedWithRetry(modelConfigId, credential, expectedDim, batch);
            if (vectors.size() != batch.size()) {
                throw new BusinessException(ErrorCode.UPSTREAM_ERROR,
                        "Embedding 返回条数与请求不一致（可能错位），整批判失败");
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

    /**
     * 取凭据。
     *
     * <p>🔴 缺 provider 实现时<b>明确报错</b>，不静默兜底：模型管理（基础 D）
     * 还没接上时，向量化必须失败并说清原因，不能悄悄换成别的来源。
     */
    private EmbeddingCredentialProvider.EmbeddingCredential resolveCredential(Long modelConfigId) {
        EmbeddingCredentialProvider provider = credentialProvider.getIfAvailable();
        if (provider == null) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "模型管理未注入 Embedding 凭据（缺少 EmbeddingCredentialProvider 实现），无法向量化");
        }
        EmbeddingCredentialProvider.EmbeddingCredential credential = provider.getCredential(modelConfigId);
        if (credential == null
                || isBlank(credential.apiKey())
                || isBlank(credential.baseUrl())
                || isBlank(credential.modelName())) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "模型管理返回的 Embedding 凭据不完整（apiKey / baseUrl / modelName）");
        }
        return credential;
    }

    /**
     * 探活专用：只打一次上游，<b>不重试</b>。
     *
     * <p>探活是健康检查，不是业务调用：重试（默认最多 3 次 × 读到 30s 超时）
     * 会把一次 ping 拖到分钟级，前端必然先超时 —— 而它要的只是「通 / 不通」这一个结论。
     * 失败直接抛出，由调用方转成 {@code reachable=false} + 原因。
     */
    public List<float[]> embedOnce(Long modelConfigId, int expectedDim, List<String> texts) {
        if (modelConfigId == null) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "知识库未绑定 Embedding 模型，请重建知识库后再入库");
        }
        if (texts == null || texts.isEmpty()) {
            return List.of();
        }
        EmbeddingCredentialProvider.EmbeddingCredential credential = resolveCredential(modelConfigId);
        List<float[]> vectors = call(credential, expectedDim, texts);
        if (vectors.size() != texts.size()) {
            throw new BusinessException(ErrorCode.UPSTREAM_ERROR,
                    "Embedding 返回条数与请求不一致（可能错位）");
        }
        for (float[] vector : vectors) {
            if (vector.length != expectedDim) {
                throw new BusinessException(ErrorCode.VECTOR_DIM_MISMATCH,
                        "embedding dim mismatch: expect " + expectedDim + " got " + vector.length);
            }
        }
        return vectors;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private List<float[]> embedWithRetry(Long modelConfigId,
                                         EmbeddingCredentialProvider.EmbeddingCredential credential,
                                         int expectedDim,
                                         List<String> batch) {
        BusinessException last = null;
        for (int attempt = 0; attempt <= RETRY_BACKOFF_MS.length; attempt++) {
            try {
                int chars = batch.stream().mapToInt(String::length).sum();
                log.debug("[knowledge] direct embed modelConfigId={} batch={} chars={}",
                        modelConfigId, batch.size(), chars);
                return call(credential, expectedDim, batch);
            } catch (BusinessException e) {
                last = e;
                // 只有显式标记为「可重试」的上游失败才重试；403/400/404、Key 失效重试无意义
                if (!(e instanceof RetryableUpstreamException) || attempt == RETRY_BACKOFF_MS.length) {
                    throw e;
                }
                sleep(RETRY_BACKOFF_MS[attempt], modelConfigId);
            }
        }
        throw last == null
                ? new BusinessException(ErrorCode.UPSTREAM_ERROR, "Embedding 调用失败")
                : last;
    }

    /** 直连服务商：OpenAI 兼容的 {@code POST {baseUrl}/embeddings} */
    private List<float[]> call(EmbeddingCredentialProvider.EmbeddingCredential credential,
                               int expectedDim,
                               List<String> batch) {
        JsonNode root;
        try {
            // 刻意不传 dimensions。
            // dimensions 并非所有 OpenAI 兼容服务商都支持：siliconflow 的
            // /v1/embeddings 收到该参数直接返回 400（code 20015），
            // 传了等于让这类服务商整体不可用。
            //
            // 原本担心的「上游默认维度随版本漂移」由下方 embed() 内的向量长度校验兜住：
            // vector.length != expectedDim 时抛 VECTOR_DIM_MISMATCH（44003），
            // 入库直接失败而不是默默错位。校验返回事实比要求上游听话更可靠。
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("model", credential.modelName());
            body.put("input", batch);
            root = embeddingRestClient.post()
                    .uri(URI.create(embeddingsUri(credential.baseUrl())))
                    .header("Authorization", "Bearer " + credential.apiKey())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(JsonNode.class);
        } catch (RestClientResponseException e) {
            throw EmbeddingHttpFailure.of(e.getStatusCode().value(), CHANNEL, KEY_HINT);
        } catch (ResourceAccessException e) {
            // 连接失败/读超时：上游临时故障，值得退避后重试
            throw new RetryableUpstreamException("Embedding 直连上游超时或不可达");
        }
        if (root == null) {
            throw new RetryableUpstreamException("Embedding 直连上游返回为空");
        }
        JsonNode data = root.path("data");
        if (!data.isArray()) {
            throw new BusinessException(ErrorCode.UPSTREAM_ERROR, "Embedding 直连响应缺少 data 数组");
        }
        List<float[]> vectors = new ArrayList<>(data.size());
        for (JsonNode item : data) {
            JsonNode embedding = item.path("embedding");
            if (!embedding.isArray()) {
                throw new BusinessException(ErrorCode.UPSTREAM_ERROR,
                        "Embedding 直连响应缺少 embedding 字段");
            }
            float[] vector = new float[embedding.size()];
            for (int i = 0; i < embedding.size(); i++) {
                vector[i] = (float) embedding.get(i).asDouble();
            }
            vectors.add(vector);
        }
        return vectors;
    }

    /**
     * 拼直连地址。
     *
     * <p>规则已抽到 {@link com.minicoze.server.common.http.OpenAiEndpoints}：
     * 这段逻辑原本在本类和 modelmanagement 的探活里各写一份，最终漂移成了
     * 「探活拼出 /embeddings/embeddings 回 404，而实际向量化正常」的故障。
     * 保留本方法作为薄委托，是为了不打散调用点。
     */
    static String embeddingsUri(String baseUrl) {
        return com.minicoze.server.common.http.OpenAiEndpoints.embeddingsUri(baseUrl);
    }

    private void sleep(long millis, Long modelConfigId) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            throw new BusinessException(ErrorCode.UPSTREAM_ERROR,
                    "Embedding 调用被中断 modelConfigId=" + modelConfigId);
        }
    }
}
