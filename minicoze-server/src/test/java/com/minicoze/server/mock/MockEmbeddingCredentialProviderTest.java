package com.minicoze.server.mock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.knowledge.service.EmbeddingCredentialProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * mock 凭据下发通道的归类测试（不起 Spring 上下文）。
 *
 * <p>🔴 这一层是「模型管理要不要把凭据交给 RAG」的决策点：
 * 停用 / 服务商不可用 / 非 embedding 类型的模型，mock 都不许下发凭据，
 * 否则 RAG 会拿着一把本不该拿的 Key 去打服务商。
 */
@DisplayName("Mock 凭据下发通道")
class MockEmbeddingCredentialProviderTest {

    private MockEmbeddingCredentialProvider provider;

    @BeforeEach
    void setUp() {
        provider = new MockEmbeddingCredentialProvider("/api");
        provider.usePort(18080);
    }

    @Test
    @DisplayName("active embedding 模型 → 下发 (apiKey, baseUrl, modelName)")
    void activeEmbeddingModelGetsCredential() {
        EmbeddingCredentialProvider.EmbeddingCredential credential =
                provider.getCredential(1900000000000000001L);

        assertThat(credential.apiKey()).isEqualTo("mock-key-123456");
        assertThat(credential.modelName()).isEqualTo("text-embedding-v4");
        assertThat(credential.baseUrl()).isEqualTo(
                "http://localhost:18080/api/mock-model-service/provider/v1");
    }

    @Test
    @DisplayName("1536 维模型 → 下发的 modelName 随之不同")
    void otherModelGetsItsOwnName() {
        assertThat(provider.getCredential(1900000000000000003L).modelName())
                .isEqualTo("text-embedding-v3");
    }

    @Test
    @DisplayName("模型不存在 → 40401")
    void unknownModelIsNotFound() {
        assertThatThrownBy(() -> provider.getCredential(1900000000000009999L))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.MODEL_CONFIG_NOT_FOUND));
    }

    @Test
    @DisplayName("模型停用 → 44007")
    void disabledModelIsRejected() {
        assertThatThrownBy(() -> provider.getCredential(1900000000000000002L))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.MODEL_STATUS_ILLEGAL));
    }

    @Test
    @DisplayName("服务商与模型同时停用 → 40400（优先于 44007）")
    void providerDisabledWinsOverModelDisabled() {
        assertThatThrownBy(() -> provider.getCredential(1900000000000000005L))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.NOT_FOUND));
    }

    @Test
    @DisplayName("非 embedding 类型 → 40000")
    void chatModelIsRejected() {
        assertThatThrownBy(() -> provider.getCredential(1900000000000000004L))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.PARAM_INVALID));
    }

    @Test
    @DisplayName("modelConfigId 为空 → 40000")
    void nullIdIsRejected() {
        assertThatThrownBy(() -> provider.getCredential(null))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.PARAM_INVALID));
    }
}
