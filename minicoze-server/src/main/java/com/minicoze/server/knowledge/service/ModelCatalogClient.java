package com.minicoze.server.knowledge.service;

import java.util.List;

/**
 * 模型管理（基础 D）目录 —— <b>只管元数据</b>。
 *
 * <p>目录来源是<b>进程内调用基础 D 的 Service</b>（{@code ModelManagementCatalogProvider}）：
 * 同一 Spring 工程内的两个模块，目录查询不必绕 HTTP；
 * 基础 D 的列表接口是面向前端的（只认用户身份），内部服务身份走不通。
 *
 * <p>列表只读元数据（不含任何凭据）。
 *
 * <p>🔴 <b>这里不再有向量化委托</b>：向量化改为 RAG 直连模型服务商
 * （凭据由模型管理注入，见 {@link EmbeddingCredentialProvider}），
 * 模型管理的 {@code POST /internal/models/{id}/embeddings} RAG 不再调用。
 */
public interface ModelCatalogClient {

    /**
     * 可用 embedding 模型（status=active && model_type=embedding && embedding_dim>0 && 未删）。
     * modelType 用于建库校验时区分「非 embedding 类型」（40000）。
     */
    record EmbeddingModel(Long id, String name, String modelName, String providerCode,
                          Integer embeddingDim, String status, String modelType,
                          /** 该模型支持的向量维度档位（CSV）；null = 仅支持 embeddingDim 这一档 */
                          String embeddingDims) {
    }

    List<EmbeddingModel> listEmbeddingModels();

    /** 探活专用：跳过缓存，反映模型目录的真实可达性 */
    List<EmbeddingModel> listEmbeddingModelsFresh();

    /**
     * 建库校验：不存在/已删 → 40401；停用 → 44007；非 embedding/维度非法 → 40000
     *
     * 🔴 viewerId 必须传当前用户：传 null（平台视角）时目录不过滤
     * {@code created_by}，任何登录用户都能引用别人的模型建库 ——
     * 等于用自己的库花别人的模型额度，且库主人之外的人打开该库会读不到模型（40401）。
     *
     * 系统内置模型（{@code created_by = 0 / NULL}）仍然放行 —— 目录的 SQL 过滤
     * 与基础 D 的 {@code detail} 口径一致：「本人 + 系统内置」。
     *
     * @param viewerId 当前用户；{@code null} 表示内部通道（平台视角，不校验归属）
     */
    EmbeddingModel requireEmbeddingModel(Long modelConfigId, Long viewerId);

    /**
     * 视觉模型（用于「视觉模型兜底」的库级选择；只读元数据，不含凭据）。
     */
    record VisionModel(Long id, String name, String modelName, String providerCode,
                       String status, String modelType) {
    }

    /**
     * 选择视觉模型时的校验：null → 40000；不存在/已删 → 40401；停用 → 44007；
     * 类型不是 vision → 40000。
     *
     * <p>默认实现直接拒绝：历史测试桩只关心 embedding 目录，不应因为接口新增方法就编译失败；
     * 真实现见 {@code ModelManagementCatalogProvider}。
     */
    default VisionModel requireVisionModel(Long modelConfigId, Long viewerId) {
        throw new com.minicoze.server.common.exception.BusinessException(
                com.minicoze.server.common.ErrorCode.PARAM_INVALID, "视觉模型校验未实现");
    }
}
