package com.minicoze.server.common.exception;

import com.minicoze.server.common.ErrorCode;

/**
 * 业务异常：由 GlobalExceptionHandler 统一翻译成 Result{code, message}。
 * 为什么需要：Service 若用返回 null / false 表达失败就丢失了「为什么」，只能靠调用方猜。
 * 「traceId 查不到行」是参数错误，「会话已中断」是 409 拒绝继续，处置完全不同。
 * 不该用它的场景：查不到数据走 Optional，不抛异常；可预期的输入错误交给校验器拦。
 * 例外是内部回调——Python 拿不存在的 traceId 来调属于协议违约，才抛。
 * HTTP 状态码由 handler 按 ErrorCode.getHttpStatus() 决定，本异常不自行决定。
 * 两种构造器必须同码同态：(int, String) 没有枚举对象，handler 会用 fromCode 反查；
 * 新增码若只走这个构造器而枚举里没登记，就会退成 200，所以自定义码前先补枚举。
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

    /** message 覆盖错误码的默认文案 */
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

    /** 供 Result.fail 用的业务码数值 */
    public int getCode() {
        if (customCode != null) {
            return customCode;
        }
        return errorCode != null ? errorCode.getCode() : 50000;
    }
}
