package com.minicoze.server.common;

/**
 * 统一响应结构：{ "code": 0, "message": "ok", "data": null }
 * <p>业务失败仍返回 HTTP 200，用 code != 0 表达；仅未捕获系统异常返回 HTTP 500，body 结构不变。
 * <p>占位数据约定：列表类接口 data 为 []，单对象类接口 data 为 null，不混用。
 */
public class Result<T> {

    private int code;
    private String message;
    private T data;

    public Result() {
    }

    public Result(int code, String message, T data) {
        this.code = code;
        this.message = message;
        this.data = data;
    }

    /** 成功：列表传 []，单对象传 null */
    public static <T> Result<T> success(T data) {
        return new Result<>(ErrorCode.OK.getCode(), ErrorCode.OK.getMessage(), data);
    }

    public static <T> Result<T> fail(int code, String message) {
        return new Result<>(code, message, null);
    }

    public static <T> Result<T> fail(ErrorCode errorCode) {
        return new Result<>(errorCode.getCode(), errorCode.getMessage(), null);
    }

    public int getCode() {
        return code;
    }

    public void setCode(int code) {
        this.code = code;
    }

    public String getMessage() {
        return message;
    }

    public void setMessage(String message) {
        this.message = message;
    }

    public T getData() {
        return data;
    }

    public void setData(T data) {
        this.data = data;
    }
}
