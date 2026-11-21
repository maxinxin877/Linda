package com.minicoze.server.knowledge.service.impl;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.knowledge.service.ModelCatalogClient;
import com.minicoze.server.modelmanagement.service.ModelConfigService;
import com.minicoze.server.modelmanagement.vo.ModelConfigPageVO;
import com.minicoze.server.modelmanagement.vo.ModelConfigVO;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Service;

/**
 * 模型目录来源：<b>进程内调用基础 D</b>（同进程 Service 接口）。
 *
 * <p>基础 D（模型管理）与 RAG 是同一个 Spring Boot 工程内的两个模块，
 * 目录查询不需要绕一圈 HTTP：本类直接调 {@link ModelConfigService#list}，
 * {@code viewerId} 传 {@code null} 表示「平台视角、不过滤租户」——
 * 这正是基础 D {@code ModelConfigService#list} 契约里写明的服务间用法。
 *
 * <p>🔴 <b>为什么不走 HTTP</b>：基础 D 的 {@code GET /api/models} 是<b>面向前端</b>的接口，
 * 无条件 {@code requireUserId()}，内部服务身份（{@code service:internal}）会被判 40100；
 * 而基础 D 与 RAG 本就是同一 Spring 工程内的两个模块，回环一次 HTTP 没有意义。
 *
 * <p>🔴 <b>不缓存</b>：走 HTTP 时缓存是为了省一次远程调用；进程内查询就是一次本地 SQL，
 * 缓存反而制造「刚在模型管理里建好的模型，建库却说 40401」的错判。
 *
 * <p>🔴 <b>代价</b>：RAG 编译期依赖基础 D 的 Service 接口
 * （docs/08 §2.2 允许跨模块只调对方 Service 接口）。
 * 将来模型管理拆成独立进程时，这条通道要改回 HTTP。
 */
@Service
public class ModelManagementCatalogProvider implements ModelCatalogClient {

    /** 每页条数：与基础 D 的 pageSize 上限一致 */
    private static final int PAGE_SIZE = 100;
    /** 翻页护栏：防止 total 撒谎导致无限翻页 */
    private static final int MAX_PAGES = 100;

    /** 平台视角：不按 created_by 过滤 */
    private static final Long VIEWER_ALL = null;

    private final ModelConfigService modelConfigService;

    public ModelManagementCatalogProvider(ModelConfigService modelConfigService) {
        this.modelConfigService = modelConfigService;
    }

    @Override
    public List<EmbeddingModel> listEmbeddingModels() {
        return fetchAll(true, "embedding").stream()
                .filter(ModelManagementCatalogProvider::isUsable)
                .toList();
    }

    @Override
    public List<EmbeddingModel> listEmbeddingModelsFresh() {
        return listEmbeddingModels();
    }

    @Override
    public EmbeddingModel requireEmbeddingModel(Long modelConfigId) {
        if (modelConfigId == null) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "embeddingModelId 必填");
        }
        for (EmbeddingModel model : fetchAll(false, null)) {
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
        throw new BusinessException(ErrorCode.MODEL_CONFIG_NOT_FOUND, "Embedding 模型配置不存在或已删除");
    }

    @Override
    public VisionModel requireVisionModel(Long modelConfigId) {
        if (modelConfigId == null) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "开启视觉模型兜底时必须选择视觉模型");
        }
        for (EmbeddingModel model : fetchAll(false, "vision")) {
            if (!modelConfigId.equals(model.id())) {
                continue;
            }
            if (!"active".equalsIgnoreCase(model.status())) {
                throw new BusinessException(ErrorCode.MODEL_STATUS_ILLEGAL, "视觉模型配置已停用");
            }
            if (!"vision".equalsIgnoreCase(model.modelType())) {
                throw new BusinessException(ErrorCode.PARAM_INVALID, "所选模型不是视觉理解类型");
            }
            return new VisionModel(model.id(), model.name(), model.modelName(),
                    model.providerCode(), model.status(), model.modelType());
        }
        throw new BusinessException(ErrorCode.MODEL_CONFIG_NOT_FOUND, "视觉模型配置不存在或已删除");
    }

    /**
     * 翻页拉全。
     *
     * @param onlyAvailable true 时只要 active 且服务商 active 的模型
     * @param modelType     模型类型；{@code null} 表示不过滤（含 chat / 停用，供建库校验归类）
     */
    private List<EmbeddingModel> fetchAll(boolean onlyAvailable, String modelType) {
        List<EmbeddingModel> all = new ArrayList<>();
        for (int page = 1; page <= MAX_PAGES; page++) {
            ModelConfigPageVO pageData = modelConfigService.list(
                    null, null, null, onlyAvailable, modelType, page, PAGE_SIZE, VIEWER_ALL);
            if (pageData == null || pageData.list() == null || pageData.list().isEmpty()) {
                break;
            }
            all.addAll(toModels(pageData.list()));
            if (all.size() >= pageData.total()) {
                break;
            }
        }
        return List.copyOf(all);
    }

    private static List<EmbeddingModel> toModels(List<ModelConfigVO> list) {
        List<EmbeddingModel> models = new ArrayList<>(list.size());
        for (ModelConfigVO vo : list) {
            models.add(new EmbeddingModel(
                    Long.parseLong(vo.id()),
                    vo.name(),
                    vo.modelName(),
                    vo.providerCode(),
                    vo.embeddingDim(),
                    vo.status(),
                    vo.modelType(),
                    vo.embeddingDims()));
        }
        return models;
    }

    private static boolean isUsable(EmbeddingModel model) {
        return "active".equalsIgnoreCase(model.status())
                && "embedding".equalsIgnoreCase(model.modelType())
                && model.embeddingDim() != null
                && model.embeddingDim() > 0;
    }
}
