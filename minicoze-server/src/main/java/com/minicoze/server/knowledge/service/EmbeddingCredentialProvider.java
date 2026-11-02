package com.minicoze.server.knowledge.service;

/**
 * Embedding 凭据的取用通道。
 *
 * <p>RAG 传 modelConfigId，对方返回直连模型服务商所需的 apiKey / baseUrl / modelName。
 *
 * <p>实现方有两个，互斥：
 * <ul>
 *   <li>正式链路：RAG 模块内的 {@code ModelManagementCredentialProvider}，
 *       转接基础 D 的 {@code ModelGatewayService#credentials(Long)}（同进程 Service 调用）；</li>
 *   <li>联调链路：{@code mock} 包内的 {@code MockEmbeddingCredentialProvider}，
 *       模型管理未就绪时充当替身。</li>
 * </ul>
 *
 * <p>🔴 <b>apiKey 是明文</b>：RAG 侧拿到后直连模型服务商，因此本接口改变了
 * 「RAG 零接触凭据」的旧口径。约束随之转移：Key 只在内存中流转，
 * 不落盘、不写日志、不进异常消息与 trace、不进任何 VO 与响应体。
 */
public interface EmbeddingCredentialProvider {

    /**
     * 直连模型服务商所需的凭据。
     *
     * @param apiKey    明文 API Key（仅内存流转）
     * @param baseUrl   OpenAI 兼容<b>根路径</b>（RAG 在其后拼 {@code /embeddings}），
     *                  如 {@code https://dashscope.aliyuncs.com/compatible-mode/v1}
     * @param modelName 当前生效的模型名，如 {@code text-embedding-v4}
     */
    record EmbeddingCredential(String apiKey, String baseUrl, String modelName) {
    }

    /**
     * 按模型配置 id 取凭据。
     *
     * <p>模型配置不存在 / 已停用 / 服务商不可用时抛
     * {@code BusinessException}（模型管理侧自行选码，RAG 原样透传）。
     */
    EmbeddingCredential getCredential(Long modelConfigId);
}
