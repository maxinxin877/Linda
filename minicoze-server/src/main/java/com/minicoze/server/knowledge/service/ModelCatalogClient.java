package com.minicoze.server.knowledge.service;

import java.util.List;

/**
 * 模型管理（基础 D）客户端 —— <b>只管元数据</b>。
 *
 * <p>按 review/15 §6 方案 B，列表走模型管理的正式接口：
 * <pre>
 * 列表  GET  {base-url}/models?modelType=embedding&amp;onlyAvailable=true   （分页，RAG 翻页拉全）
 * </pre>
 * 列表只读元数据（不含任何凭据）；失败码在 RAG 边界翻译为团队码，绝不透传对方的码。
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
                          Integer embeddingDim, String status, String modelType) {
    }

    List<EmbeddingModel> listEmbeddingModels();

    /** 探活专用：跳过缓存，反映模型目录的真实可达性 */
    List<EmbeddingModel> listEmbeddingModelsFresh();

    /** 建库校验：不存在/已删 → 40401；停用 → 44007；非 embedding/维度非法 → 40000 */
    EmbeddingModel requireEmbeddingModel(Long modelConfigId);
}
