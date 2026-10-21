package com.minicoze.server.knowledge.service.impl;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.knowledge.service.Embedder;
import com.minicoze.server.knowledge.service.ModelCatalogClient;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 一期正式实现：委托模型管理拿向量（RAG 全程不接触明文 Key）。
 *
 * <p>职责：分批（默认 32）、指数退避重试（仅可重试类失败）、维度校验（≠ 冻结维度 → 44003）。
 * 日志只记 modelConfigId / 批次数 / 字符数，禁止记向量内容。
 */
@Component
public class DelegateEmbedder implements Embedder {

    private static final Logger log = LoggerFactory.getLogger(DelegateEmbedder.class);
    private static final long[] RETRY_BACKOFF_MS = {500L, 2000L};

    private final ModelCatalogClient modelCatalogClient;

    @Value("${minicoze.knowledge.embed-batch-size:32}")
    private int batchSize;

    public DelegateEmbedder(ModelCatalogClient modelCatalogClient) {
        this.modelCatalogClient = modelCatalogClient;
    }

    @Override
    public String name() {
        return "delegate";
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
        int size = batchSize <= 0 ? 32 : batchSize;
        List<float[]> result = new ArrayList<>(texts.size());
        for (int from = 0; from < texts.size(); from += size) {
            List<String> batch = texts.subList(from, Math.min(from + size, texts.size()));
            ModelCatalogClient.EmbedResult embedResult = embedWithRetry(modelConfigId, batch);
            if (embedResult.vectors().size() != batch.size()) {
                throw new BusinessException(ErrorCode.UPSTREAM_ERROR,
                        "Embedding 返回条数与请求不一致（可能错位），整批判失败");
            }
            for (float[] vector : embedResult.vectors()) {
                if (vector.length != expectedDim) {
                    throw new BusinessException(ErrorCode.VECTOR_DIM_MISMATCH,
                            "embedding dim mismatch: expect " + expectedDim + " got " + vector.length);
                }
                result.add(vector);
            }
        }
        return result;
    }

    private ModelCatalogClient.EmbedResult embedWithRetry(Long modelConfigId, List<String> batch) {
        BusinessException last = null;
        for (int attempt = 0; attempt <= RETRY_BACKOFF_MS.length; attempt++) {
            try {
                int chars = batch.stream().mapToInt(String::length).sum();
                log.debug("[knowledge] delegate embed modelConfigId={} batch={} chars={}",
                        modelConfigId, batch.size(), chars);
                return modelCatalogClient.embed(modelConfigId, batch);
            } catch (BusinessException e) {
                last = e;
                // 只有「上游超时/限流/5xx」可重试；Key 失效、维度不符、配置错误重试无意义
                if (e.getErrorCode() != ErrorCode.UPSTREAM_ERROR || attempt == RETRY_BACKOFF_MS.length) {
                    throw e;
                }
                sleep(RETRY_BACKOFF_MS[attempt], modelConfigId);
            }
        }
        throw last == null
                ? new BusinessException(ErrorCode.UPSTREAM_ERROR, "Embedding 调用失败")
                : last;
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