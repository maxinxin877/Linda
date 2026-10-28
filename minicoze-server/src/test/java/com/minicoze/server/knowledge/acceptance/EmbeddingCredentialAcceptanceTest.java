package com.minicoze.server.knowledge.acceptance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.knowledge.service.EmbeddingCredentialProvider;
import com.minicoze.server.knowledge.service.impl.ModelManagementCredentialProvider;
import com.minicoze.server.knowledge.support.RagInfraTestBase;
import com.minicoze.server.modelmanagement.service.ApiKeyCryptoService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Stage 2 acceptance：Embedding 凭据下发通道（模型管理 → RAG → 直连服务商）。
 *
 * <p>被验的是 RAG 侧适配器 {@link ModelManagementCredentialProvider}：
 * 它转接基础 D 的 {@code ModelGatewayService#credentials(Long)}，
 * 产出直连所需的 {@code (apiKey, baseUrl, modelName)}。
 *
 * <p>🔴 本测试只证明「凭据能拿到且形态正确」，
 * <b>不</b>向真实服务商发请求 —— 上游那一跳由
 * {@link EmbeddingDirectCallAcceptanceTest} 用假服务商覆盖。
 */
@DisplayName("Stage 2 - Embedding 凭据下发通道验收")
class EmbeddingCredentialAcceptanceTest extends RagInfraTestBase {

    /** 测试用主密钥：Base64("0123456789abcdef0123456789abcdef")，非任何环境真实密钥 */
    private static final String TEST_AES_KEY =
            "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=";

    private static final long QWEN_PROVIDER_ID = 1900000000000001003L;
    private static final String QWEN_BASE_URL =
            "https://dashscope.aliyuncs.com/compatible-mode/v1";
    private static final long EMBEDDING_CONFIG_ID = 1900000000000009001L;
    private static final String PLAIN_KEY = "sk-test-only-key-0001";

    @DynamicPropertySource
    static void modelProperties(DynamicPropertyRegistry registry) {
        registry.add("minicoze.model.api-key.aes-key", () -> TEST_AES_KEY);
    }

    @Autowired
    private ModelManagementCredentialProvider credentialProvider;

    @Autowired
    private ApiKeyCryptoService apiKeyCryptoService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    @DisplayName("可用模型：下发明文 apiKey + 服务商 baseUrl + modelName")
    void issuesUsableCredential() {
        seedEmbeddingConfig("active");

        EmbeddingCredentialProvider.EmbeddingCredential credential =
                credentialProvider.getCredential(EMBEDDING_CONFIG_ID);

        assertThat(credential).isNotNull();
        assertThat(credential.apiKey()).isEqualTo(PLAIN_KEY);
        assertThat(credential.baseUrl()).isEqualTo(QWEN_BASE_URL);
        assertThat(credential.modelName()).isEqualTo("text-embedding-v4");
    }

    @Test
    @DisplayName("模型配置自身的 base_url 覆盖服务商默认地址")
    void modelBaseUrlOverridesProviderBaseUrl() {
        seedEmbeddingConfig("active", "https://example.internal/v1");

        EmbeddingCredentialProvider.EmbeddingCredential credential =
                credentialProvider.getCredential(EMBEDDING_CONFIG_ID);

        assertThat(credential.baseUrl()).isEqualTo("https://example.internal/v1");
    }

    @Test
    @DisplayName("模型停用 → 44007（不是「凭据为空」）")
    void disabledModelRejected() {
        seedEmbeddingConfig("disabled");

        assertThatThrownBy(() -> credentialProvider.getCredential(EMBEDDING_CONFIG_ID))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode())
                        .isEqualTo(ErrorCode.MODEL_STATUS_ILLEGAL.getCode()));
    }

    @Test
    @DisplayName("模型配置不存在 → 40401")
    void missingModelRejected() {
        assertThatThrownBy(() -> credentialProvider.getCredential(EMBEDDING_CONFIG_ID + 1))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode())
                        .isEqualTo(ErrorCode.MODEL_CONFIG_NOT_FOUND.getCode()));
    }

    private void seedEmbeddingConfig(String status) {
        seedEmbeddingConfig(status, null);
    }

    private void seedEmbeddingConfig(String status, String baseUrl) {
        ApiKeyCryptoService.EncryptedApiKey encrypted = apiKeyCryptoService.encrypt(PLAIN_KEY);
        jdbcTemplate.update("""
                        INSERT INTO model_config
                            (id, provider_code, name, model_name, model_type, embedding_dim,
                             base_url, api_key_cipher, api_key_iv, api_key_prefix,
                             status, created_by, created_at, updated_at)
                        VALUES (?, 'qwen', '验收用 embedding 模型', 'text-embedding-v4', 'embedding',
                                1024, ?, ?, ?, ?, ?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                        ON CONFLICT (id) DO UPDATE
                           SET status = EXCLUDED.status,
                               base_url = EXCLUDED.base_url,
                               api_key_cipher = EXCLUDED.api_key_cipher,
                               api_key_iv = EXCLUDED.api_key_iv,
                               api_key_prefix = EXCLUDED.api_key_prefix
                        """,
                EMBEDDING_CONFIG_ID, baseUrl, encrypted.cipher(), encrypted.iv(),
                encrypted.prefix(), status, TEST_USER_ID);
    }
}
