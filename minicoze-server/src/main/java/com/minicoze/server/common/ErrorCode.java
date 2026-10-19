package com.minicoze.server.common;

/**
 * 本阶段固定错误码，业务错误码后续扩展。
 *
 * <p>⚠️ <b>与契约的已知不一致（待拍板，见 MEMORY §9）</b>：
 * 契约 {@code docs/api.md} 规定参数错误为 {@code 40001}，本骨架用的是 {@code 40000}；
 * 契约还定义了 40400 / 40900 / 40901 / 42900 / 50401，本骨架尚未补齐。
 * 改动属 breaking change，须与基础 C 同步后再动，<b>不要单方面改</b>。
 */
public enum ErrorCode {

    /** 成功 */
    OK(0, "ok"),
    /** 参数校验失败。⚠️ 契约为 40001，本骨架为 40000，待统一 */
    PARAM_INVALID(40000, "参数校验失败"),
    /** 未认证或令牌无效（由安全链以 HTTP 401 返回；内部通道令牌错误也复用此码） */
    UNAUTHORIZED(40100, "未认证或令牌无效"),
    /** 已认证但无权限（由安全链以 HTTP 403 返回） */
    FORBIDDEN(40300, "无权限"),
    /** 会话已被中断或归档，禁止继续操作（trace 反查时命中 ABORTED 也复用此码） */
    CONVERSATION_ABORTED(40900, "会话已中断"),
    /** 服务器内部错误 */
    INTERNAL_ERROR(50000, "服务器内部错误"),
    /**
     * Agent 或下游不可用。
     * <p>典型触发：Python 服务不可达 / 流式中断 / 出站 traceId 读回比对不一致
     * （{@code TraceMismatchException}）。
     */
    UPSTREAM_ERROR(50201, "Agent 或下游服务不可用");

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
