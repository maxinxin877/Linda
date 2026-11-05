package com.minicoze.sdk.exception;

/**
 * SDK 唯一对外异常类型。
 *
 * <p>三种来源统一包成它：
 * <ul>
 *   <li>HTTP 非 2xx（401/429/5xx）</li>
 *   <li>业务 code != 0（如 42900 限流、40101 Key 无效）</li>
 *   <li>网络层失败（连接超时、对端断开）</li>
 * </ul>
 *
 * <p>🔴 {@code traceId} 是排查的钥匙：把它打进日志，服务端能一秒定位这次调用。
 */
public class MinicozeException extends RuntimeException {

    private final int httpStatus;
    private final int code;
    private final String traceId;

    public MinicozeException(String message, int httpStatus, int code, String traceId, Throwable cause) {
        super(message, cause);
        this.httpStatus = httpStatus;
        this.code = code;
        this.traceId = traceId;
    }

    public int getHttpStatus() {
        return httpStatus;
    }

    public int getCode() {
        return code;
    }

    public String getTraceId() {
        return traceId;
    }

    /**
     * 是否值得重试：限流（429）与服务端错误（5xx）可重试；
     * 鉴权失败（401）、参数错误（400）重试一万次也一样。
     */
    public boolean isRetryable() {
        return httpStatus == 429 || httpStatus >= 500;
    }

    @Override
    public String toString() {
        return "MinicozeException{httpStatus=" + httpStatus
                + ", code=" + code
                + ", traceId='" + traceId + '\''
                + ", message=" + getMessage() + '}';
    }
}
