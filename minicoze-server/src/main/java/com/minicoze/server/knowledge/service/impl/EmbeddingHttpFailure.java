package com.minicoze.server.knowledge.service.impl;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;

/**
 * 直连上游（模型服务商）的 HTTP 状态 → 团队错误码映射。
 *
 * <p>直连之后，RAG 自己面对服务商的原始响应，错误语义不再由模型管理翻译，
 * 只能靠 HTTP 状态判断：403/400/404 重试多少次都不会变，429/5xx 才是临时故障。
 *
 * <p>ENV 兜底路径（{@code EnvEmbedder}）走的是同一套服务商，语义完全一致，
 * 因此两处共用本映射，只是文案里的通道名与 Key 提示不同。
 */
final class EmbeddingHttpFailure {

    private EmbeddingHttpFailure() {
    }

    /**
     * @param status  上游 HTTP 状态码
     * @param channel 通道名（{@code ENV embedding} / {@code Embedding 直连}），用于文案
     * @param keyHint Key 出处提示（哪个配置项 / 谁下发的）
     */
    static BusinessException of(int status, String channel, String keyHint) {
        if (status == 401) {
            return new BusinessException(ErrorCode.API_KEY_INVALID,
                    channel + " 鉴权失败（HTTP 401）：请检查 " + keyHint);
        }
        if (status == 403) {
            return new BusinessException(ErrorCode.UPSTREAM_ERROR,
                    channel + " 上游拒绝访问（HTTP 403）");
        }
        if (status == 404) {
            return new BusinessException(ErrorCode.UPSTREAM_ERROR,
                    channel + " 上游返回 404：上游地址或模型名配置有误");
        }
        if (status == 429 || status >= 500) {
            return new RetryableUpstreamException(channel + " 上游不可用（HTTP " + status + "）");
        }
        return new BusinessException(ErrorCode.UPSTREAM_ERROR,
                channel + " 上游返回失败（HTTP " + status + "）");
    }
}
