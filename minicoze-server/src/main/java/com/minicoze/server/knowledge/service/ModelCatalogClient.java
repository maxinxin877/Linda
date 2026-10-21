package com.minicoze.server.knowledge.service;

import com.minicoze.server.knowledge.vo.EmbeddingProbeVO;
import java.util.List;

/**
 * 模型管理（基础 D）客户端。
 *
 * <p>接口1 GET /model-configs?type=embedding：只读元数据（不含任何凭据）。
 * 接口2 POST /embeddings/embed：委托调用，传 modelConfigId + inputs 拿向量。
 * 失败码在 RAG 边界翻译为团队码（见 specs/rag-kb/00-frozen-decisions.md §4 / C7）。
 */
public interface ModelCatalogClient {

    /**
     * 可用 embedding 模型（status=active && model_type=embedding && embedding_dim>0 && 未删）。
     * modelType 用于建库校验时区分「非 embedding 类型」（40000）。
     */
    record EmbeddingModel(Long id, String name, String modelName, String providerCode,
                          Integer embeddingDim, String status, String modelType) {
    }

    /** 委托返回结果：vectors 与 inputs 顺序等长 */
    record EmbedResult(List<float[]> vectors, int dim, String modelName) {
    }

    List<EmbeddingModel> listEmbeddingModels();

    /** 建库校验：不存在/已删 → 40401；停用 → 44007；非 embedding/维度非法 → 40000 */
    EmbeddingModel requireEmbeddingModel(Long modelConfigId);

    /** 委托调用（单批）；失败抛 BusinessException（已翻译为团队码） */
    EmbedResult embed(Long modelConfigId, List<String> inputs);

    /** 2.17 探活：不可达也返回 code=0 + reachable=false */
    EmbeddingProbeVO probe();
}