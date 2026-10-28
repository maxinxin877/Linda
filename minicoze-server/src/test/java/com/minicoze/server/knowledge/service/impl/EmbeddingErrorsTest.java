package com.minicoze.server.knowledge.service.impl;

import static org.assertj.core.api.Assertions.assertThat;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 错误码翻译的回归测试（review/15 §4 对齐口径）。
 *
 * <p>🔴 这层翻译是「RAG 不把对方码透给前端」的唯一保障：
 * 一旦漏掉某个码位，40400/50201 这类码会直接出现在接口响应和
 * {@code knowledge_document.failed_reason} 里，前端与运维都无从解读。
 *
 * <p>两条路径各有各的翻译：模型管理<b>列表接口</b>按业务码翻译
 * （{@link EmbeddingErrors}），直连<b>模型服务商</b>按 HTTP 状态翻译
 * （{@link EmbeddingHttpFailure}）。
 */
@DisplayName("Embedding 错误码翻译")
class EmbeddingErrorsTest {

    @Test
    @DisplayName("40401 → 40401 MODEL_CONFIG_NOT_FOUND")
    void modelConfigNotFound() {
        assertThat(EmbeddingErrors.byCode(40401, "x").getErrorCode())
                .isEqualTo(ErrorCode.MODEL_CONFIG_NOT_FOUND);
    }

    @Test
    @DisplayName("40000 / 40400 → 40000 PARAM_INVALID（参数非法 / 服务商不可用）")
    void paramInvalid() {
        assertThat(EmbeddingErrors.byCode(40000, "x").getErrorCode())
                .isEqualTo(ErrorCode.PARAM_INVALID);
        BusinessException providerGone = EmbeddingErrors.byCode(40400, "x");
        assertThat(providerGone.getErrorCode()).isEqualTo(ErrorCode.PARAM_INVALID);
        assertThat(providerGone.getMessage()).contains("服务商");
    }

    @Test
    @DisplayName("40400 不可重试：配置问题不是上游临时故障")
    void providerGoneIsNotRetryable() {
        assertThat(EmbeddingErrors.byCode(40400, "x"))
                .isNotInstanceOf(RetryableUpstreamException.class);
    }

    @Test
    @DisplayName("44007 → 44007 MODEL_STATUS_ILLEGAL（停用）")
    void modelDisabled() {
        assertThat(EmbeddingErrors.byCode(44007, "x").getErrorCode())
                .isEqualTo(ErrorCode.MODEL_STATUS_ILLEGAL);
    }

    @Test
    @DisplayName("44003 → 44003 VECTOR_DIM_MISMATCH（维度护栏）")
    void dimensionMismatch() {
        assertThat(EmbeddingErrors.byCode(44003, "x").getErrorCode())
                .isEqualTo(ErrorCode.VECTOR_DIM_MISMATCH);
    }

    @Test
    @DisplayName("50201 / 50401 → 50201 UPSTREAM_ERROR 且可重试")
    void upstreamError() {
        assertThat(EmbeddingErrors.byCode(50201, "x").getErrorCode())
                .isEqualTo(ErrorCode.UPSTREAM_ERROR);
        assertThat(EmbeddingErrors.byCode(50401, "x").getErrorCode())
                .isEqualTo(ErrorCode.UPSTREAM_ERROR);
        assertThat(EmbeddingErrors.byCode(50201, "x")).isInstanceOf(RetryableUpstreamException.class);
        assertThat(EmbeddingErrors.byCode(50401, "x")).isInstanceOf(RetryableUpstreamException.class);
    }

    @Test
    @DisplayName("列表接口 40101 → 50201「内部令牌不匹配」，不报 API_KEY_INVALID")
    void authFailureIsNotApiKeyInvalid() {
        BusinessException ex = EmbeddingErrors.byCode(40101, "x");
        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.UPSTREAM_ERROR);
        assertThat(ex.getErrorCode()).isNotEqualTo(ErrorCode.API_KEY_INVALID);
        assertThat(ex.getMessage()).contains("令牌");
        assertThat(ex).isNotInstanceOf(RetryableUpstreamException.class);
    }

    @Test
    @DisplayName("旧码 44006 / 44008 / 44009 不再按旧语义翻译")
    void legacyCodesAreNoLongerInterpreted() {
        assertThat(EmbeddingErrors.byCode(44006, "x").getErrorCode())
                .isNotEqualTo(ErrorCode.MODEL_CONFIG_NOT_FOUND);
        assertThat(EmbeddingErrors.byCode(44008, "x").getErrorCode())
                .isNotEqualTo(ErrorCode.PARAM_INVALID);
        assertThat(EmbeddingErrors.byCode(44009, "x"))
                .isNotInstanceOf(RetryableUpstreamException.class);
    }

    @Test
    @DisplayName("未知码 → 兜底 50201，绝不透出原始数字")
    void unknownCode_fallsBackToUpstreamError() {
        BusinessException ex = EmbeddingErrors.byCode(99999, "兜底");

        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.UPSTREAM_ERROR);
        assertThat(ex.getMessage()).doesNotContain("99999");
    }

    @Test
    @DisplayName("直连路径 HTTP 状态兜底：401→Key 无效、404→地址/模型名配错、5xx→可重试")
    void httpStatusFallback() {
        assertThat(EmbeddingHttpFailure.of(401, "Embedding 直连", "模型管理下发的 apiKey").getErrorCode())
                .isEqualTo(ErrorCode.API_KEY_INVALID);
        assertThat(EmbeddingHttpFailure.of(404, "Embedding 直连", "模型管理下发的 apiKey").getErrorCode())
                .isEqualTo(ErrorCode.UPSTREAM_ERROR);
        assertThat(EmbeddingHttpFailure.of(500, "Embedding 直连", "模型管理下发的 apiKey").getErrorCode())
                .isEqualTo(ErrorCode.UPSTREAM_ERROR);
    }

    @Test
    @DisplayName("直连路径 404 → 上游地址或模型名配错（不是「委托接口不存在」）")
    void directHttp404IsAddressOrModelName() {
        BusinessException ex = EmbeddingHttpFailure.of(404, "Embedding 直连", "模型管理下发的 apiKey");
        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.UPSTREAM_ERROR);
        assertThat(ex.getMessage()).contains("上游地址或模型名");
    }

    @Test
    @DisplayName("直连路径 403 → 上游不可用，但不可重试")
    void forbiddenIsNotRetryable() {
        BusinessException ex = EmbeddingHttpFailure.of(403, "Embedding 直连", "模型管理下发的 apiKey");
        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.UPSTREAM_ERROR);
        assertThat(ex).isNotInstanceOf(RetryableUpstreamException.class);
    }

    @Test
    @DisplayName("直连路径 5xx / 429 → 可重试的上游失败")
    void serverErrorsAreRetryable() {
        assertThat(EmbeddingHttpFailure.of(500, "Embedding 直连", "k"))
                .isInstanceOf(RetryableUpstreamException.class);
        assertThat(EmbeddingHttpFailure.of(429, "Embedding 直连", "k"))
                .isInstanceOf(RetryableUpstreamException.class);
        assertThat(EmbeddingErrors.byCode(50201, "x")).isInstanceOf(RetryableUpstreamException.class);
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
    @DisplayName("列表接口的业务码一律不可重试")
    void listCodeIsNeverRetryable() {
        assertThat(EmbeddingErrors.byListCode(50201, "x"))
                .isNotInstanceOf(RetryableUpstreamException.class);
        assertThat(EmbeddingErrors.byListCode(50401, "x"))
                .isNotInstanceOf(RetryableUpstreamException.class);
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
