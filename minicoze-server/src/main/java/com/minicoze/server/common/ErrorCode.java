package com.minicoze.server.common;

/**
 * 本阶段固定错误码，业务错误码后续扩展。
 */
public enum ErrorCode {

    /** 成功 */
    OK(0, "ok"),
    /** 参数校验失败 */
    PARAM_INVALID(40000, "参数校验失败"),
    /** 未认证或令牌无效（由安全链以 HTTP 401 返回） */
    UNAUTHORIZED(40100, "未认证或令牌无效"),
    /** 已认证但无权限（由安全链以 HTTP 403 返回） */
    FORBIDDEN(40300, "无权限"),
    /** 服务器内部错误 */
    INTERNAL_ERROR(50000, "服务器内部错误");

    private final int code;
    private final String message;

    ErrorCode(int code, String message) {
        this.code = code;
        this.message = message;
    }

    public int getCode() {
        return code;
    }

    public String getMessage() {
        return message;
    }
}
