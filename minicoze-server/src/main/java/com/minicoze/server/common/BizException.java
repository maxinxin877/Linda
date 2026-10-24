package com.minicoze.server.common;

/**
 * 业务异常，由 GlobalExceptionHandler 统一捕获返回 Result
 */
public class BizException extends RuntimeException {
    private final int code;

    public BizException(int code, String message) {
        super(message);
        this.code = code;
    }

    public int getCode() {
        return code;
    }
}