package com.minicoze.server.common;

import com.minicoze.server.security.TraceIdContext;

/**
 * 统一响应结构：{ "code": 0, "message": "ok", "data": null, "traceId": "..." }
 * 失败时 HTTP 状态按 ErrorCode 逐条映射，可能是 4xx/5xx，也可能是 200（400xx / 440xx 段）。
 * 判结果只读 body 的 code，不要靠 HTTP 状态分流。
 * 占位约定：列表接口 data 为 []，单对象接口为 null，不混用。
 * traceId 是 32 位小写 hex，让前端和排查侧直接从响应体取，不必翻响应头。
 * 用普通只读 getter 就够，不需要 ResponseBodyAdvice 或 Jackson Module：三条序列化路径
 * （正常返回、GlobalExceptionHandler 与 RestAuthenticationEntryPoint 手写）用的是同一个
 * ObjectMapper，都会走 getter。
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

    /**
     * 链路追踪 ID（32 位小写 hex），现取 TraceIdContext。
     * 刻意不给 setter：值只能来自 ThreadLocal，手工塞一个会让响应里的 traceId 与本次请求不符，
     * 比没有更糟。非请求线程返回 null 且不兜底生成，配合 jackson 的 always 策略仍写出
     * "traceId": null，前端可区分「无 traceId」与「字段不存在」。
     */
    public String getTraceId() {
        return TraceIdContext.get();
    }
}