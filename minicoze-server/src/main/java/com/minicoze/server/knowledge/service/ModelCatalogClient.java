package com.minicoze.server.knowledge.service;

import com.minicoze.server.knowledge.vo.EmbeddingProbeVO;
import java.util.List;

/**
 * 模型管理（基础 D）客户端。
 *
 * <p>按 review/15 §6 方案 B，直接调用模型管理的<b>正式接口</b>：
 * <pre>
 * 列表  GET  {base-url}/models?modelType=embedding&amp;onlyAvailable=true   （分页，RAG 翻页拉全）
 * 委托  POST {base-url}/internal/models/{modelConfigId}/embeddings  body {"input":[...]}
 * </pre>
 * 列表只读元数据（不含任何凭据）；失败码在 RAG 边界翻译为团队码，绝不透传对方的码。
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