package com.minicoze.server.knowledge.service.impl;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.knowledge.entity.KnowledgeBaseEntity;
import com.minicoze.server.knowledge.service.Embedder;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * 按知识库选择向量化实现。
 *
 * <p>🔴 为什么抽出来：索引 Job（写向量）与切片写接口（改内容后重算向量）
 * 都必须用<b>同一个</b> Embedder，且必须用知识库冻结的 {@code embedding_dim}。
 * 两处各写一份选择逻辑，迟早会出现「索引用 A、改内容用 B」的错配 ——
 * 表现出来是改了内容但检索命中不变，且极难排查。
 *
 * <p>规则：库绑定了模型（embeddingModelId != null）→ 直连模型管理；
 * 没绑定 → 仅 local/dev 的 ENV 兜底可用。
 */
@Component
public class EmbedderResolver {

    private final DirectEmbedder directEmbedder;
    private final ObjectProvider<EnvEmbedder> envEmbedderProvider;

    public EmbedderResolver(DirectEmbedder directEmbedder,
                            ObjectProvider<EnvEmbedder> envEmbedderProvider) {
        this.directEmbedder = directEmbedder;
        this.envEmbedderProvider = envEmbedderProvider;
    }

    /**
     * 取该库应当使用的 Embedder。
     *
     * @throws BusinessException 库未绑定模型且 ENV 兜底未开启（44000）
     */
    public Embedder resolve(KnowledgeBaseEntity kb) {
        if (kb.getEmbeddingModelId() != null) {
            return directEmbedder;
        }
        EnvEmbedder envEmbedder = envEmbedderProvider.getIfAvailable();
        if (envEmbedder == null || !envEmbedder.isEnabled()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "知识库未绑定 Embedding 模型，无法向量化，请重建知识库");
        }
        return envEmbedder;
    }
}
