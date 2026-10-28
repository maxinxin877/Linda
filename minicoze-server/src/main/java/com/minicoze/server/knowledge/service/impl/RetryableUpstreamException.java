package com.minicoze.server.knowledge.service.impl;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;

/**
 * 「可重试」的上游失败（429 / 5xx / 超时 / 连接失败）。
 *
 * <p>把「能不能重试」从错误码猜测改成显式类型：403/400/404 这类重试无意义的失败
 * 走普通 BusinessException，调用方一律直接抛出不重试。
 */
final class RetryableUpstreamException extends BusinessException {

    private static final long serialVersionUID = 1L;

    RetryableUpstreamException(String message) {
        super(ErrorCode.UPSTREAM_ERROR, message);
    }
}
