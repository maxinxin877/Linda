package com.minicoze.server.knowledge.service;

import com.minicoze.server.knowledge.vo.EmbeddingProbeVO;
import com.minicoze.server.knowledge.vo.ModelEmbeddingProbeVO;

/**
 * 2.17 Embedding 探活。
 *
 * <p>拆出独立服务的原因：探活要同时看两条链路 ——
 * 模型目录（模型管理 HTTP 列表）与向量化（直连服务商）——
 * 两者归不同的上游，混在一个 client 里只会让边界越来越糊。
 */
public interface EmbeddingProbeService {

    /** 探活：不可达也返回 code=0 + reachable=false */
    EmbeddingProbeVO probe();

    /**
     * 探活单个模型：真的按指定维度发一次 embed 请求。
     *
     * @param modelConfigId 模型配置 ID
     * @param dim           探活维度；null 时用模型配置的默认维度
     * @return 探活结果；不可达也是正常返回（reachable=false + reason）
     */
    ModelEmbeddingProbeVO probeModel(Long modelConfigId, Integer dim);
}
