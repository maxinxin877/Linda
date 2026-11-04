package com.minicoze.server.modelmanagement.service;

import com.minicoze.server.modelmanagement.vo.ModelCredentialsVO;

/**
 * 执行面：向外提供「怎么调某个模型」的凭据。
 *
 * <p>本模块**不再代调上游**（2026-10-25 起）：无论对话还是向量化，
 * 都由调用方拿到凭据后直连上游模型服务。
 *
 * <p>调用方式：<b>同进程模块注入本接口</b>（核心 B / 核心 E）。
 * 本接口<b>没有 HTTP 出口</b>；将来若真要跨进程调用，需重新设计一条带鉴权的通道。
 *
 * <p>🔴 {@link #credentials(Long)} 会返回<b>明文 API Key</b>，因此：
 * 调用方不得落库、不得打日志、不得回传前端或写入任何可观测存储；
 * 服务端日志只记录 {@code modelConfigId}。
 */
public interface ModelGatewayService {

    /**
     * 下发模型调用凭据：{@code baseUrl + apiKey + modelName}。
     *
     * <p>支持 <b>chat 与 embedding 两种模型</b>——调用方按模型类型自行拼：
     * <ul>
     *   <li>对话：{@code POST {baseUrl}/chat/completions}，body 的 {@code model} 用 {@code modelName}；</li>
     *   <li>向量化：{@code POST {baseUrl}/embeddings}，同样用 {@code modelName}。</li>
     * </ul>
     *
     * <p>不可用时抛 {@code 40401}（模型不存在 / 已删）、{@code 44007}（模型停用）、
     * {@code 40400}（服务商不存在 / 停用）。
     *
     * @param modelConfigId 模型配置 ID
     * @return 凭据（含明文 API Key）
     */
    ModelCredentialsVO credentials(Long modelConfigId);
}
