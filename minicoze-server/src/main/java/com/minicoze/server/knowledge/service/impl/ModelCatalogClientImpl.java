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
 * 模型管理客户端实现（列表 / 委托 embed / 2.17 探活）。
 *
 * <p>🔑 按 <b>review/15 §6 方案 B</b>：RAG 直接调用模型管理的<b>正式接口</b>，不再等对方做兼容层。
 * <pre>
 * 列表  GET  {base-url}/models?modelType=embedding&amp;onlyAvailable=true&amp;page=1&amp;pageSize=100
 * 委托  POST {base-url}/internal/models/{modelConfigId}/embeddings   body {"input":[...]}
 * </pre>
 *
 * <p>🔴 <b>列表必须翻页拉全</b>：模型管理的列表接口默认分页（pageSize 上限 100），
 * 而 RAG 建库校验要靠「全量列表里有没有这一条」区分「不存在(40401) / 已停用(44007) / 非 embedding(40000)」。
 * 只取第一页会把「排在第 21 条之后」误判成「模型不存在」——跑得通但结果错。
 *
 * <p>安全约束：只读元数据，本类不接触、不解析、不记录任何 Key 或密文；
 * 日志最多记 modelConfigId 与批次数/字符数。
 */
@Service
public class ModelCatalogClientImpl implements ModelCatalogClient {

    private static final Logger log = LoggerFactory.getLogger(ModelCatalogClientImpl.class);
    private static final long CACHE_TTL_MS = 60_000L;

    /** 翻页拉全时每页条数（模型管理侧 pageSize 上限 100，取满） */
    private static final int LIST_PAGE_SIZE = 100;
    /** 翻页护栏：最多翻这么多页，防止 total 撒谎导致无限翻页 */
    private static final int MAX_LIST_PAGES = 100;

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
        List<EmbeddingModel> usable = fetchAllPages("modelType=embedding&onlyAvailable=true", false).stream()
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
                    .uri("/internal/models/{modelConfigId}/embeddings", modelConfigId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("input", inputs))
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
        // 正式契约的响应字段是 embeddings / dimensions（不是兼容层的 vectors / dim）
        JsonNode vectorsNode = data.path("embeddings");
        if (!vectorsNode.isArray()) {
            throw new BusinessException(ErrorCode.UPSTREAM_ERROR, "Embedding 委托响应缺少 embeddings");
        }
        List<float[]> vectors = new ArrayList<>(vectorsNode.size());
        for (JsonNode vectorNode : vectorsNode) {
            float[] vector = new float[vectorNode.size()];
            for (int i = 0; i < vectorNode.size(); i++) {
                vector[i] = (float) vectorNode.get(i).asDouble();
            }
            vectors.add(vector);
        }
        int dim = data.path("dimensions").asInt(0);
        if (dim <= 0 && !vectors.isEmpty()) {
            // 响应没带 dimensions 时以实际向量长度兜底（DelegateEmbedder 还会按冻结维度再校验一次）
            dim = vectors.get(0).length;
        }
        // 正式接口不回 modelName，用本地目录里的模型名兜底
        return new EmbedResult(vectors, dim, resolveModelName(modelConfigId));
    }

    /** 从已缓存的目录里取模型名；缓存未命中时返回空串（仅用于日志，不影响判定） */
    private String resolveModelName(Long modelConfigId) {
        for (EmbeddingModel model : cachedAllModels) {
            if (modelConfigId != null && modelConfigId.equals(model.id())) {
                return model.modelName();
            }
        }
        return "";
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

    /**
     * 全量列表（<b>翻页拉全</b>）：不带 {@code modelType} / {@code onlyAvailable} 过滤，
     * 逐页取回全部行，供建库校验归类使用。
     *
     * <p>失败时返回空列表（诊断信息缺失，退化为 40401 归类）；中途某页失败时返回<b>已取到的部分</b>，
     * 同样按「查不到 → 40401」处理，不抛错打断建库。
     */
    private List<EmbeddingModel> fetchAllModels() {
        return fetchAllPages("", true);
    }

    /**
     * 按查询条件翻页拉全。
     *
     * @param query         附加查询条件（如 {@code modelType=embedding&onlyAvailable=true}），空串表示不过滤
     * @param swallowErrors true = 失败时返回已取到的部分（诊断列表用，失败退化为「查不到」）；
     *                      false = 失败直接抛（可用列表用，探活要靠它判断「不可达」）
     */
    private List<EmbeddingModel> fetchAllPages(String query, boolean swallowErrors) {
        List<EmbeddingModel> all = new ArrayList<>();
        try {
            for (int page = 1; page <= MAX_LIST_PAGES; page++) {
                String uri = "/models?" + (query.isEmpty() ? "" : query + "&")
                        + "page=" + page + "&pageSize=" + LIST_PAGE_SIZE;
                ListPage pageData = fetchModels(uri);
                all.addAll(pageData.items());
                if (!hasMorePages(pageData, all.size())) {
                    break;
                }
            }
        } catch (Exception e) {
            if (!swallowErrors) {
                throw e;
            }
            log.debug("[knowledge] 模型列表不可用，建库校验归类退化为「不存在」：{}", e.getMessage());
        }
        return List.copyOf(all);
    }

    /**
     * 是否还有下一页。
     *
     * <p>终止条件（按优先级）：
     * <ol>
     *   <li>本页为空 —— 对方没有更多数据（硬兜底，任何情况下都会停）；</li>
     *   <li>响应带 {@code total} 且已取条数 ≥ total —— 以对方的 total 为准（正常路径）；</li>
     *   <li>响应不带 {@code total} 时，本页条数 &lt; 请求的 pageSize —— 视为最后一页。</li>
     * </ol>
     *
     * <p>🔴 为什么不能拿「本页条数 &lt; pageSize」当主判据：对方可能把 pageSize 压到比我们请求的更小
     * （正式接口上限 100，我们请求的也是 100，但实现变了就会失配），
     * 那样第一页就会提前收尾，<b>后面的模型永远查不到</b> —— 正是「跑得通但结果错」的那类坑。
     */
    private boolean hasMorePages(ListPage pageData, int collected) {
        List<EmbeddingModel> items = pageData.items();
        if (items.isEmpty()) {
            return false;
        }
        Integer total = pageData.total();
        if (total != null) {
            return collected < total;
        }
        return items.size() >= LIST_PAGE_SIZE;
    }

    /** 列表接口的一页：行 + total（total 可能缺失） */
    private record ListPage(List<EmbeddingModel> items, Integer total) {
    }

    private ListPage fetchModels(String uri) {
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
            return new ListPage(List.of(), null);
        }
        int code = root.path("code").asInt(0);
        if (code != 0) {
            throw EmbeddingErrors.byListCode(code, "模型列表接口返回失败");
        }
        JsonNode data = root.path("data");
        JsonNode list = data.isArray() ? data : data.path("list");
        Integer total = data.path("total").isNumber() ? data.path("total").asInt() : null;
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
        return new ListPage(List.copyOf(models), total);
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