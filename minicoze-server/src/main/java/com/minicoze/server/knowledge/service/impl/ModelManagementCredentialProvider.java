package com.minicoze.server.knowledge.service.impl;

import com.minicoze.server.knowledge.service.EmbeddingCredentialProvider;
import com.minicoze.server.modelmanagement.service.ModelGatewayService;
import com.minicoze.server.modelmanagement.vo.ModelCredentialsVO;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

/**
 * Embedding 凭据取用通道：对接基础 D（模型管理）的 {@link ModelGatewayService}。
 *
 * <p>基础 D 的 {@code ModelGatewayService#credentials(Long)} 是同进程 Service 接口，
 * 返回明文 Key 的凭据 VO —— 形态与本接口一致（apiKey / baseUrl / modelName），
 * 这里只做一次转接，RAG 侧其余代码不必知道模型管理的存在。
 *
 * <p>🔴 <b>明文 Key 的纪律</b>：拿到即用，不落库、不打日志、不进异常消息、
 * 不进任何 VO 与响应体。转接过程中也不做日志输出。
 *
 * <p>🔴 <b>mock 开启时本类不注册</b>（与 {@code MockEmbeddingCredentialProvider} 互斥）：
 * 联调期两个 Bean 同时存在会让凭据来源变得不确定。
 * 开关关闭且基础 D 未就绪时，{@code DirectEmbedder} 会明确报错，不静默兜底。
 */
@Service
@ConditionalOnProperty(name = "minicoze.mock.model-service.enabled",
        havingValue = "false", matchIfMissing = true)
public class ModelManagementCredentialProvider implements EmbeddingCredentialProvider {

    private final ModelGatewayService modelGatewayService;

    public ModelManagementCredentialProvider(ModelGatewayService modelGatewayService) {
        this.modelGatewayService = modelGatewayService;
    }

    @Override
    public EmbeddingCredential getCredential(Long modelConfigId) {
        ModelCredentialsVO credentials = modelGatewayService.credentials(modelConfigId);
        if (credentials == null) {
            return null;
        }
        return new EmbeddingCredential(
                credentials.apiKey(), credentials.baseUrl(), credentials.modelName());
    }
}
