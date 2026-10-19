package com.minicoze.server.common;

/**
 * 业务异常：携带错误码，由全局异常处理器转换为统一响应结构。
 */
public class ResultException extends RuntimeException {

    private final ErrorCode errorCode;

    public ResultException(ErrorCode errorCode) {
        super(errorCode.getMessage());
        this.errorCode = errorCode;
    }

    public ResultException(ErrorCode errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    public ErrorCode getErrorCode() {
        return errorCode;
    }
}
