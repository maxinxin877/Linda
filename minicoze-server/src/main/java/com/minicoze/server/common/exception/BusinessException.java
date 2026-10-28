package com.minicoze.server.common.exception;

import com.minicoze.server.common.ErrorCode;

/**
 * 业务异常：由 {@code GlobalExceptionHandler} 统一翻译成 {@code Result{code, message}}。
 *
 * <p><b>为什么需要它</b>：Service 表达失败若用返回 {@code null} / {@code false}，
 * 就丢失了「为什么失败」，只能靠调用方猜。本项目里「traceId 查不到行」（参数错误）
 * 与「会话已中断」（409 拒绝继续）处置完全不同，必须区分。
 *
 * <p><b>不要用它的场景</b>：① 「查不到数据」不是异常，走 {@code Optional} ——
 * 方案 A 里 traceId 查不到行之所以抛异常，是因为那是<b>内部回调</b>，调用方（Python）
 * 拿了一个不存在的 traceId，属于协议违约；② 可预期的用户输入错误交给校验器拦。
 *
 * <p><b>HTTP 状态码</b>：按骨架约定「业务失败 HTTP 200 + code≠0」（见 {@code docs/api.md}，
 * 与旧技术文档的 409/404 写法冲突，尚未拍板 E1），本异常<b>不自行改成 409</b>。
 */
public class BusinessException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final ErrorCode errorCode;
    private final Integer customCode;

    public BusinessException(ErrorCode errorCode) {
        super(errorCode.getMessage());
        this.errorCode = errorCode;
        this.customCode = null;
    }

    /** message 会覆盖错误码的默认文案。 */
    public BusinessException(ErrorCode errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
        this.customCode = null;
    }

    public BusinessException(int customCode, String message) {
        super(message);
        this.errorCode = null;
        this.customCode = customCode;
    }

    public ErrorCode getErrorCode() {
        return errorCode;
    }

    /** 供 {@code Result.fail} 用的业务码数值。 */
    public int getCode() {
        if (customCode != null) {
            return customCode;
        }
        return errorCode != null ? errorCode.getCode() : 50000;
    }
}
