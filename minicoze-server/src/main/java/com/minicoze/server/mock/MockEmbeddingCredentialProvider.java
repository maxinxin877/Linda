package com.minicoze.server.mock;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.knowledge.service.EmbeddingCredentialProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.web.context.WebServerInitializedEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.stereotype.Component;

/**
 * 模型管理（基础 D）「下发 Embedding 凭据」能力的 mock 实现。
 *
 * <p>RAG 直连模型服务商的形态：RAG 传 {@code modelConfigId}，对方返回
 * {@code (apiKey, baseUrl, modelName)}，RAG 自己去调服务商的 {@code /embeddings}。
 * 本类就是基础 D 那一侧的替身。
 *
 * <p>🔴 <b>mock 现在只替模型服务商这一个上游</b>：
 * {@link MockEmbeddingProviderController} —— OpenAI 兼容的 {@code POST /embeddings}。
 * 模型目录那一侧不再由 mock 负责：目录已改为进程内调用基础 D
 * （{@code ModelManagementCatalogProvider}），mock 的 HTTP 列表端点随之删除。
 * 本类的模型元数据仍取自 {@link MockModelCatalog}（固定 5 条），
 * 用来模拟「基础 D 下发凭据时按模型 id 找到对应模型」这一步。
 *
 * <p>🔴 <b>apiKey 是明文</b>：这是「RAG 直连」带来的口径变化，Key 只在内存里流转，
 * 不落盘、不写日志、不进任何响应体（本类也不把 Key 打进日志）。
 *
 * <p>开关关闭时本类不注册（{@code @ConditionalOnProperty}），
 * 此时 RAG 的 {@code DirectEmbedder} 会因为拿不到凭据而明确报错，不会静默兜底。
 */
@Component
@ConditionalOnProperty(name = "minicoze.mock.model-service.enabled", havingValue = "true")
public class MockEmbeddingCredentialProvider
        implements EmbeddingCredentialProvider, ApplicationListener<WebServerInitializedEvent> {

    /** mock 侧的假 Key；与 {@code MockEmbeddingProviderController} 的校验保持一致 */
    static final String MOCK_API_KEY = "mock-key-123456";

    /** mock 服务商在应用内的路径前缀 */
    static final String PROVIDER_PATH = "/mock-model-service/provider/v1";

    private final String contextPath;

    /**
     * 服务商根地址（含实际端口）。
     *
     * <p>端口必须在 Web 服务器就绪后才拿得到（{@code server.port} 可能是 0 / RANDOM_PORT），
     * 所以这里延迟到 {@link #onApplicationEvent} 再赋值。
     */
    private volatile String baseUrl;

    public MockEmbeddingCredentialProvider(@Value("${server.servlet.context-path:/api}") String contextPath) {
        this.contextPath = normalizeContextPath(contextPath);
    }

    @Override
    public void onApplicationEvent(WebServerInitializedEvent event) {
        usePort(event.getWebServer().getPort());
    }

    /** 绑定实际端口后算出服务商地址（包级可见，便于不起 Spring 上下文时直接断言） */
    void usePort(int port) {
        this.baseUrl = "http://localhost:" + port + contextPath + PROVIDER_PATH;
    }

    @Override
    public EmbeddingCredential getCredential(Long modelConfigId) {
        if (modelConfigId == null) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "modelConfigId 必填");
        }
        MockModelCatalog.MockModel model = MockModelCatalog.find(String.valueOf(modelConfigId))
                .orElseThrow(() -> new BusinessException(ErrorCode.MODEL_CONFIG_NOT_FOUND,
                        "模型配置不存在或已删除：" + modelConfigId));
        // 服务商级不可用优先于模型级停用：两者同时停用时归 40400，
        // 否则调用方会拿到 44007（"改用别的模型"），而真正的原因是服务商整体不可用。
        if (!"active".equalsIgnoreCase(model.providerStatus())) {
            throw new BusinessException(ErrorCode.NOT_FOUND,
                    "模型服务商不存在或已停用：" + model.providerCode());
        }
        if (!"active".equalsIgnoreCase(model.status())) {
            throw new BusinessException(ErrorCode.MODEL_STATUS_ILLEGAL,
                    "模型配置已停用：" + model.id());
        }
        if (!"embedding".equalsIgnoreCase(model.modelType())) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "引用的模型不是 Embedding 类型：" + model.id());
        }
        if (baseUrl == null) {
            throw new BusinessException(ErrorCode.UPSTREAM_ERROR,
                    "mock 服务商地址尚未就绪（Web 服务器未启动完成）");
        }
        return new EmbeddingCredential(MOCK_API_KEY, baseUrl, model.modelName());
    }

    private static String normalizeContextPath(String raw) {
        String path = raw == null ? "" : raw.trim();
        if (path.isEmpty() || "/".equals(path)) {
            return "";
        }
        if (!path.startsWith("/")) {
            path = "/" + path;
        }
        while (path.endsWith("/")) {
            path = path.substring(0, path.length() - 1);
        }
        return path;
    }
}
