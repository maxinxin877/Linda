package com.minicoze.server.common;

import com.minicoze.server.security.TraceIdContext;

/**
 * 统一响应结构：{ "code": 0, "message": "ok", "data": null, "traceId": "..." }
 * <p>业务失败仍返回 HTTP 200，用 code != 0 表达；仅未捕获系统异常返回 HTTP 500，body 结构不变。
 * <p>占位数据约定：列表类接口 data 为[]，单对象类接口 data 为 null，不混用。
 *
 * <p><b>traceId 字段</b>（2026-10-19 团队约定新增）：32 位小写 hex，
 * 便于前端与排查侧直接从任意响应体取到 traceId，不必翻响应头。
 *
 * <p>🔴 <b>普通只读 getter 就够，不需要 {@code ResponseBodyAdvice} 或 Jackson Module</b> ——
 * 三条序列化路径（{@code @ResponseBody} 正常返回、{@code GlobalExceptionHandler} 手写
 * {@code writeValueAsString}、{@code RestAuthenticationEntryPoint} 手写
 * {@code writeValueAsString}）<b>用的是同一个 ObjectMapper，都会走 getter</b>。
 * 容易误判成「Advice 覆盖不到手写序列化所以 getter 也不行」——
 * 那只说明 Advice 层覆盖不到，不代表序列化层不经过 getter。
 *
 * @see com.minicoze.server.security.TraceIdContext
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
     * 链路追踪 ID（32 位小写 hex），<b>只读</b>，现取 {@link TraceIdContext#get()}。
     *
     * <p>刻意<b>不提供 setter</b>：值只能来自 ThreadLocal，业务代码手工塞一个 traceId 进去
     * 会造成「响应里的 traceId 与本次请求不符」，比没有更糟。
     *
     * <p>非请求线程（定时任务 / MQ 消费 / @PreDestroy）返回 {@code null} 且<b>不兜底生成</b>；
     * 配合 {@code spring.jackson.default-property-inclusion: always} 仍写出
     * {@code "traceId": null}，前端可据此区分「无 traceId」与「字段不存在」。
     */
    public String getTraceId() {
        return TraceIdContext.get();
    }
}