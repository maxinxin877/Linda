package com.minicoze.server.knowledge.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.model.BusinessException;
import com.minicoze.server.knowledge.service.ModelCatalogClient;
import com.minicoze.server.knowledge.vo.EmbeddingProbeVO;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/**
 * 模型管理客户端实现（接口1 列表 / 接口2 委托 embed / 2.17 探活）。
 *
 * <p>🔑 接口1 {@code GET /api/model-configs?type=embedding} 按约定只返回「可用」行
 * （active + embedding + dim>0），因此单靠它无法区分「不存在(40401) / 已停用(44007) / 非 embedding(40000)」。
 * 为此额外拉一次<b>不带 type 过滤</b>的全量列表做诊断归类；该调用失败时退化为「查不到 → 40401」。
 *
 * <p>安全约束：只读元数据，本类不接触、不解析、不记录任何 Key 或密文；
 * 日志最多记 modelConfigId 与批次数/字符数。
 */
@Service
public class ModelCatalogClientImpl implements ModelCatalogClient {

    private static final Logger log = LoggerFactory.getLogger(ModelCatalogClientImpl.class);
    private static final long CACHE_TTL_MS = 60_000L;

    private final RestClient modelRestClient;
    private final ObjectMapper objectMapper;

    /** 可用 embedding 模型（active + dim>0），供下拉与探活计数 */
    private volatile List<EmbeddingModel> cachedModels = List.of();
    /** 全量模型（含停用/非 embedding），供建库校验归类 */
    private volatile List<EmbeddingModel> cachedAllModels = List.of();
    private volatile long cacheExpiresAt = 0L;

    public ModelCatalogClientImpl(@Qualifier("modelRestClient") RestClient modelRestClient,
                                   ObjectMapper objectMapper) {
        this.modelRestClient = modelRestClient;
        this.objectMapper = objectMapper;
    }

    @Override
    public List<EmbeddingModel> listEmbeddingModels() {
        long now = Instant.now().toEpochMilli();
        if (now < cacheExpiresAt) {
            return cachedModels;
        }
        List<EmbeddingModel> usable = fetchModels("/model-configs?type=embedding").stream()
                .filter(ModelCatalogClientImpl::isUsable)
                .toList();
        cachedModels = usable;
        cachedAllModels = fetchAllModels();
        cacheExpiresAt = now + CACHE_TTL_MS;
        return usable;
    }

    @Override
    public EmbeddingModel requireEmbeddingModel(Long modelConfigId) {
        if (modelConfigId == null) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "embeddingModelId 必填");
        }
        listEmbeddingModels(); // 刷新缓存
        List<EmbeddingModel> all = cachedAllModels;
        for (EmbeddingModel model : all) {
            if (!modelConfigId.equals(model.id())) {
                continue;
            }
            if (!"active".equalsIgnoreCase(model.status())) {
                throw new BusinessException(ErrorCode.MODEL_STATUS_ILLEGAL, "Embedding 模型配置已停用");
            }
            if (!"embedding".equalsIgnoreCase(model.modelType())) {
                throw new BusinessException(ErrorCode.PARAM_INVALID, "引用的模型不是 Embedding 类型");
            }
            if (model.embeddingDim() == null || model.embeddingDim() <= 0) {
                throw new BusinessException(ErrorCode.PARAM_INVALID, "引用的模型未配置向量维度");
            }
            return model;
        }
        // 全量列表里也查不到：模型配置不存在或已删除
        throw new BusinessException(ErrorCode.MODEL_CONFIG_NOT_FOUND, "Embedding 模型配置不存在或已删除");
    }

    @Override
    public EmbedResult embed(Long modelConfigId, List<String> inputs) {
        JsonNode root;
        try {
            root = modelRestClient.post()
                    .uri("/embeddings/embed")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of(
                            "modelConfigId", String.valueOf(modelConfigId),
                            "inputs", inputs))
                    .retrieve()
                    .body(JsonNode.class);
        } catch (RestClientResponseException e) {
            throw translateResponse(e.getStatusCode().value(), e.getResponseBodyAsString());
        } catch (ResourceAccessException e) {
            // 连接失败/读超时：上游临时故障，值得退避后重试
            throw new RetryableUpstreamException("Embedding 委托调用超时或不可达");
        }
        if (root == null) {
            throw new RetryableUpstreamException("Embedding 委托返回为空");
        }
        int code = root.path("code").asInt(0);
        if (code != 0) {
            BusinessException known = EmbeddingErrors.byKnownCode(code);
            throw known != null ? known
                    : EmbeddingErrors.byUnknownCode(200, "Embedding 委托调用失败");
        }
        JsonNode data = root.path("data");
        JsonNode vectorsNode = data.path("vectors");
        if (!vectorsNode.isArray()) {
            throw new BusinessException(ErrorCode.UPSTREAM_ERROR, "Embedding 委托响应缺少 vectors");
        }
        List<float[]> vectors = new ArrayList<>(vectorsNode.size());
        for (JsonNode vectorNode : vectorsNode) {
            float[] vector = new float[vectorNode.size()];
            for (int i = 0; i < vectorNode.size(); i++) {
                vector[i] = (float) vectorNode.get(i).asDouble();
            }
            vectors.add(vector);
        }
        return new EmbedResult(vectors, data.path("dim").asInt(0), data.path("modelName").asText(""));
    }

    @Override
    public EmbeddingProbeVO probe() {
        List<EmbeddingModel> models;
        boolean listReachable;
        try {
            cacheExpiresAt = 0L; // 探活不吃缓存，反映真实可用性
            models = listEmbeddingModels();
            listReachable = true;
        } catch (Exception e) {
            log.warn("[knowledge] embedding 探活：模型列表不可达：{}", e.getMessage());
            models = List.of();
            listReachable = false;
        }
        boolean embedReachable = false;
        if (listReachable && !models.isEmpty()) {
            try {
                embed(models.get(0).id(), List.of("ping"));
                embedReachable = true;
            } catch (Exception e) {
                log.warn("[knowledge] embedding 探活：委托 embed 不可达：{}", e.getMessage());
            }
        }
        boolean reachable = listReachable && embedReachable && !models.isEmpty();
        log.debug("[knowledge] embedding 探活结果 list={} embed={} count={} reachable={}",
                listReachable, embedReachable, models.size(), reachable);
        return new EmbeddingProbeVO(listReachable, embedReachable, models.size());
    }

    /** 全量列表：失败时返回空列表（诊断信息缺失，退化为 40401 归类） */
    private List<EmbeddingModel> fetchAllModels() {
        try {
            return fetchModels("/model-configs");
        } catch (Exception e) {
            log.debug("[knowledge] 模型全量列表不可用，建库校验归类退化为「不存在」：{}", e.getMessage());
            return List.of();
        }
    }

    private List<EmbeddingModel> fetchModels(String uri) {
        JsonNode root;
        try {
            root = modelRestClient.get()
                    .uri(uri)
                    .retrieve()
                    .body(JsonNode.class);
        } catch (RestClientResponseException e) {
            throw translateListResponse(e.getStatusCode().value(), e.getResponseBodyAsString());
        } catch (ResourceAccessException e) {
            throw new BusinessException(ErrorCode.UPSTREAM_ERROR, "模型管理服务不可达");
        }
        if (root == null) {
            return List.of();
        }
        int code = root.path("code").asInt(0);
        if (code != 0) {
            throw EmbeddingErrors.byListCode(code, "模型列表接口返回失败");
        }
        JsonNode data = root.path("data");
        JsonNode list = data.isArray() ? data : data.path("list");
        List<EmbeddingModel> models = new ArrayList<>();
        if (list.isArray()) {
            for (JsonNode item : list) {
                models.add(new EmbeddingModel(
                        item.path("id").asLong(),
                        item.path("name").asText(""),
                        item.path("modelName").asText(item.path("model_name").asText("")),
                        item.path("providerCode").asText(""),
                        item.path("embeddingDim").asInt(item.path("embedding_dim").asInt(0)),
                        item.path("status").asText("active"),
                        item.path("modelType").asText(item.path("model_type").asText("embedding"))));
            }
        }
        return List.copyOf(models);
    }

    private static boolean isUsable(EmbeddingModel model) {
        return "active".equalsIgnoreCase(model.status())
                && "embedding".equalsIgnoreCase(model.modelType())
                && model.embeddingDim() != null
                && model.embeddingDim() > 0;
    }

    /**
     * embed 路径的失败翻译：响应体业务码决定「错误语义」，HTTP 状态决定「能不能重试」。
     *
     * <p>为什么要把两者拆开：上游有时用 403/400/404 回一个 44009/50201 这类业务码，
     * 只看业务码会白跑 2 次退避重试；而 403/400/404 重试多少次都不会变。
     */
    BusinessException translateResponse(int status, String body) {
        if (body != null && !body.isBlank()) {
            try {
                JsonNode node = objectMapper.readTree(body);
                int code = node.path("code").asInt(0);
                if (code != 0) {
                    BusinessException known = EmbeddingErrors.byKnownCode(code);
                    // 业务码不认识时不能直接判死：上游 5xx 常带自造码，
                    // 按 HTTP 状态兜底才能保留「上游临时故障可重试」语义
                    BusinessException translated = known != null ? known
                            : EmbeddingErrors.byUnknownCode(status, "Embedding 委托调用失败");
                    return demoteOnClientError(translated, status);
                }
            } catch (Exception ignored) {
                // 非 JSON 响应体，走状态码兜底
            }
        }
        return EmbeddingErrors.byHttpStatus(status);
    }

    /**
     * 命中「可重试」业务码但 HTTP 是 4xx（429 除外）时降级为不可重试。
     *
     * <p>为什么要降级：冻结口径是 403/400/404 一律不可重试；上游用这些状态回 44009/50201
     * 时按业务码判会白跑退避重试，换个身份重试结果也不会变。
     */
    private static BusinessException demoteOnClientError(BusinessException ex, int status) {
        if (ex instanceof RetryableUpstreamException && status >= 400 && status < 500 && status != 429) {
            return new BusinessException(ex.getErrorCode(), ex.getMessage());
        }
        return ex;
    }

    /**
     * 模型列表接口的失败翻译：先看响应体里的业务码，再按状态兜底。
     *
     * <p>与 embed 路径分开：列表接口 404/401 的含义完全不同（接口不存在 / 鉴权未过），
     * 不能套用「模型配置不存在」「Key 无效」那套委托端语义。
     */
    private BusinessException translateListResponse(int status, String body) {
        if (body != null && !body.isBlank()) {
            try {
                JsonNode node = objectMapper.readTree(body);
                int code = node.path("code").asInt(0);
                if (code != 0) {
                    return EmbeddingErrors.byListCode(code, "模型列表接口返回失败");
                }
            } catch (Exception ignored) {
                // 非 JSON 响应体（如本服务 404 的默认错误页），走状态码兜底
            }
        }
        return EmbeddingErrors.byListHttpStatus(status);
    }
}