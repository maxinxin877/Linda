package com.minicoze.server.knowledge.service;

import java.util.List;

/**
 * 向量化抽象。
 *
 * <p>DelegateEmbedder：一期正式实现，委托模型管理调用（RAG 零接触 Key）。
 * EnvEmbedder：仅 local/dev 联调兜底（app.embedding.allow-env-fallback=true）。
 *
 * <p>实现必须：按 inputs 顺序等长返回、校验向量维度（≠ expectedDim → 44003）、不落库。
 */
public interface Embedder {

    String name();

    /**
     * @param modelConfigId 模型配置 ID（EnvEmbedder 忽略）
     * @param expectedDim   知识库冻结的维度，返回向量长度必须等于它
     * @param texts         待向量化文本，顺序与返回一一对应
     */
    List<float[]> embed(Long modelConfigId, int expectedDim, List<String> texts);
}