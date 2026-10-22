package com.minicoze.server.knowledge.service.impl;

import static org.assertj.core.api.Assertions.assertThat;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.model.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 委托端旧码 → 团队码翻译的回归测试。
 *
 * <p>🔴 这层翻译是「RAG 不把 review 旧码透给前端」的唯一保障：
 * 一旦漏掉某个码位，44006/44009 这类码会直接出现在接口响应和
 * {@code knowledge_document.failed_reason} 里，前端与运维都无从解读。
 */
@DisplayName("Embedding 委托错误码翻译")
class EmbeddingErrorsTest {

    @Test
    @DisplayName("旧码 44006/40401 → 40401 MODEL_CONFIG_NOT_FOUND（HTTP 404）")
    void modelConfigNotFound() {
        assertThat(EmbeddingErrors.byCode(44006, "x").getErrorCode())
                .isEqualTo(ErrorCode.MODEL_CONFIG_NOT_FOUND);
        assertThat(EmbeddingErrors.byCode(40401, "x").getErrorCode())
                .isEqualTo(ErrorCode.MODEL_CONFIG_NOT_FOUND);
    }

    @Test
    @DisplayName("旧码 44007 → 44007 MODEL_STATUS_ILLEGAL（停用）")
    void modelDisabled() {
        assertThat(EmbeddingErrors.byCode(44007, "x").getErrorCode())
                .isEqualTo(ErrorCode.MODEL_STATUS_ILLEGAL);
    }

    @Test
    @DisplayName("旧码 44008 → 40000 PARAM_INVALID（非 embedding 类型）")
    void notEmbeddingType() {
        assertThat(EmbeddingErrors.byCode(44008, "x").getErrorCode())
                .isEqualTo(ErrorCode.PARAM_INVALID);
    }

    @Test
    @DisplayName("旧码 50401/40101 → 40101 API_KEY_INVALID（Key 失效）")
    void apiKeyInvalid() {
        assertThat(EmbeddingErrors.byCode(50401, "x").getErrorCode())
                .isEqualTo(ErrorCode.API_KEY_INVALID);
        assertThat(EmbeddingErrors.byCode(40101, "x").getErrorCode())
                .isEqualTo(ErrorCode.API_KEY_INVALID);
    }

    @Test
    @DisplayName("旧码 44009/50201 → 50201 UPSTREAM_ERROR（可重试类）")
    void upstreamError() {
        assertThat(EmbeddingErrors.byCode(44009, "x").getErrorCode())
                .isEqualTo(ErrorCode.UPSTREAM_ERROR);
        assertThat(EmbeddingErrors.byCode(50201, "x").getErrorCode())
                .isEqualTo(ErrorCode.UPSTREAM_ERROR);
    }

    @Test
    @DisplayName("旧码 44003 → 44003 VECTOR_DIM_MISMATCH（维度护栏）")
    void dimensionMismatch() {
        assertThat(EmbeddingErrors.byCode(44003, "x").getErrorCode())
                .isEqualTo(ErrorCode.VECTOR_DIM_MISMATCH);
    }

    @Test
    @DisplayName("未知码 → 兜底 50201，绝不透出原始数字")
    void unknownCode_fallsBackToUpstreamError() {
        BusinessException ex = EmbeddingErrors.byCode(99999, "兜底");

        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.UPSTREAM_ERROR);
        assertThat(ex.getMessage()).doesNotContain("99999");
    }

    @Test
    @DisplayName("HTTP 状态兜底：401→Key 失效、404→接口不存在、其余→上游不可用")
    void httpStatusFallback() {
        assertThat(EmbeddingErrors.byHttpStatus(401).getErrorCode())
                .isEqualTo(ErrorCode.API_KEY_INVALID);
        assertThat(EmbeddingErrors.byHttpStatus(404).getErrorCode())
                .isEqualTo(ErrorCode.UPSTREAM_ERROR);
        assertThat(EmbeddingErrors.byHttpStatus(500).getErrorCode())
                .isEqualTo(ErrorCode.UPSTREAM_ERROR);
    }

    @Test
    @DisplayName("embed 路径 404 → 上游接口不可用（不再是「配置不存在」）")
    void embedHttp404IsUpstreamInterfaceMissing() {
        assertThat(EmbeddingErrors.byHttpStatus(404).getErrorCode())
                .isEqualTo(ErrorCode.UPSTREAM_ERROR);
        assertThat(EmbeddingErrors.byHttpStatus(404).getMessage()).contains("接口不存在");
    }

    @Test
    @DisplayName("403 → 上游不可用，但不可重试")
    void forbiddenIsNotRetryable() {
        BusinessException ex = EmbeddingErrors.byHttpStatus(403);
        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.UPSTREAM_ERROR);
        assertThat(ex).isNotInstanceOf(RetryableUpstreamException.class);
    }

    @Test
    @DisplayName("5xx / 429 → 可重试的上游失败")
    void serverErrorsAreRetryable() {
        assertThat(EmbeddingErrors.byHttpStatus(500)).isInstanceOf(RetryableUpstreamException.class);
        assertThat(EmbeddingErrors.byHttpStatus(429)).isInstanceOf(RetryableUpstreamException.class);
        assertThat(EmbeddingErrors.byCode(44009, "x")).isInstanceOf(RetryableUpstreamException.class);
    }

    @Test
    @DisplayName("列表接口 404/401 → 接口不可用，绝不报「配置不存在」「Key 无效」")
    void listHttpStatusIsNotDelegateSemantics() {
        assertThat(EmbeddingErrors.byListHttpStatus(404).getErrorCode())
                .isEqualTo(ErrorCode.UPSTREAM_ERROR);
        assertThat(EmbeddingErrors.byListHttpStatus(401).getErrorCode())
                .isEqualTo(ErrorCode.UPSTREAM_ERROR);
        assertThat(EmbeddingErrors.byListHttpStatus(403).getErrorCode())
                .isEqualTo(ErrorCode.UPSTREAM_ERROR);
        assertThat(EmbeddingErrors.byListHttpStatus(500).getErrorCode())
                .isEqualTo(ErrorCode.UPSTREAM_ERROR);
    }

    @Test
    @DisplayName("ENV 路径 404 → 上游地址/模型名配错（不是「委托接口不存在」）")
    void envPath404IsNotDelegateWording() {
        BusinessException ex = EnvEmbedder.envHttpFailure(404);
        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.UPSTREAM_ERROR);
        assertThat(ex.getMessage()).doesNotContain("委托接口不存在");
        assertThat(ex.getMessage()).contains("上游地址或模型名");
    }

    @Test
    @DisplayName("ENV 路径：403/404 不可重试，429/5xx 可重试")
    void envPathRetrySemantics() {
        assertThat(EnvEmbedder.envHttpFailure(403)).isNotInstanceOf(RetryableUpstreamException.class);
        assertThat(EnvEmbedder.envHttpFailure(404)).isNotInstanceOf(RetryableUpstreamException.class);
        assertThat(EnvEmbedder.envHttpFailure(429)).isInstanceOf(RetryableUpstreamException.class);
        assertThat(EnvEmbedder.envHttpFailure(500)).isInstanceOf(RetryableUpstreamException.class);
    }
}
