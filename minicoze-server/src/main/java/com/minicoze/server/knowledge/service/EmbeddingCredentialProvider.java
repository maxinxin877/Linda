package com.minicoze.server.knowledge.service;

/**
 * Embedding 凭据的取用通道。
 *
 * <p>模型管理（基础 D）实现本接口并注册 Bean：RAG 传 modelConfigId，
 * 对方返回直连模型服务商所需的 apiKey / baseUrl / modelName。
 *
 * <p>🔴 <b>接口声明在 RAG 包里，模型管理反向实现</b>：模型管理的
 * {@code modelmanagement} 包尚未进本仓库，RAG 一旦 import 它的类型就编译不过。
 * 依赖倒置后两边各自独立编译，联调时只要模型管理注册了实现即可。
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
