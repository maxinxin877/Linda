package com.minicoze.server.common;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.common.exception.BusinessException;

import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.ConstraintViolationException;

/**
 * 全局异常处理。
 *
 * <p>HTTP 状态码取 {@link ErrorCode#getHttpStatus()}（团队错误码表第 4 列逐条标注）。
 * 不用「按 code 范围推断」：新增码若落在所有区间外会静默变200，字段声明则漏了编译不过。
 *
 * <p>直接写响应体而不走 {@code @ResponseBody}：SSE 接口的 Accept 只有
 * {@code text/event-stream}，走内容协商会二次失败并抛栈。
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    private final ObjectMapper objectMapper;

    public GlobalExceptionHandler(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /** 业务异常：Service 层语义化抛出的失败，HTTP 状态码随 {@code ErrorCode} */
    @ExceptionHandler(BusinessException.class)
    public void handleBusiness(BusinessException ex, HttpServletResponse response) throws IOException {
        // warn 而非 error：业务失败是预期内的分支，记 error 会把监控噪声放大
        log.warn("business exception: code={} message={}", ex.getCode(), ex.getMessage());
        write(response, httpStatusOf(ex.getCode()), Result.fail(ex.getCode(), ex.getMessage()));
    }

    /** {@code @Valid} 校验失败。40000 为通用参数码，HTTP 200 */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public void handleMethodArgumentNotValid(MethodArgumentNotValidException ex,
                                             HttpServletResponse response) throws IOException {
        String detail = ex.getBindingResult().getFieldErrors().stream()
                .map(error -> error.getField() + ": " + error.getDefaultMessage())
                .collect(Collectors.joining("; "));
        writeWithCode(response, ErrorCode.PARAM_INVALID,
                detail.isEmpty() ? ErrorCode.PARAM_INVALID.getMessage() : detail);
    }

    /** 方法参数约束校验失败 */
    @ExceptionHandler(ConstraintViolationException.class)
    public void handleConstraintViolation(ConstraintViolationException ex,
                                          HttpServletResponse response) throws IOException {
        writeWithCode(response, ErrorCode.PARAM_INVALID, ex.getMessage());
    }

    /** 请求体不可读（如 JSON 格式错误）：按参数问题处理 */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public void handleMessageNotReadable(HttpMessageNotReadableException ex,
                                         HttpServletResponse response) throws IOException {
        log.warn("request body not readable: {}", ex.getMessage());
        write(response, ErrorCode.PARAM_INVALID.getHttpStatus(), Result.fail(ErrorCode.PARAM_INVALID));
    }

    /** 必填请求参数缺失（如 /auth/oauth/callback 漏 provider）：客户端错误，不能落兜底 500 */
    @ExceptionHandler(MissingServletRequestParameterException.class)
    public void handleMissingParam(MissingServletRequestParameterException ex,
                                   HttpServletResponse response) throws IOException {
        log.warn("missing request parameter: {}", ex.getParameterName());
        writeWithCode(response, ErrorCode.PARAM_INVALID, "缺少必要参数: " + ex.getParameterName());
    }

    /** 参数类型不匹配（如把非数字传给 Long 参数）：同属客户端参数错误 */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public void handleTypeMismatch(MethodArgumentTypeMismatchException ex,
                                   HttpServletResponse response) throws IOException {
        log.warn("argument type mismatch: name={} value={}", ex.getName(), ex.getValue());
        writeWithCode(response, ErrorCode.PARAM_INVALID, "参数类型不正确: " + ex.getName());
    }

    /** Accept 头无法满足（406）：不写 body，且不计入兜底 500 */
    @ExceptionHandler(HttpMediaTypeNotAcceptableException.class)
    public void handleNotAcceptable(HttpMediaTypeNotAcceptableException ex,
                                    HttpServletResponse response) {
        log.warn("no acceptable representation: {}", ex.getMessage());
        response.setStatus(HttpStatus.NOT_ACCEPTABLE.value());
    }

    /** 请求方法不支持（405）：客户端错误，不写 body、不计入兜底 500 */
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public void handleMethodNotSupported(HttpRequestMethodNotSupportedException ex,
                                         HttpServletResponse response) {
        log.warn("request method not supported: {}", ex.getMessage());
        response.setStatus(HttpStatus.METHOD_NOT_ALLOWED.value());
    }

    /** 路径/静态资源不存在：返回 404，避免被兜底改写成 500（如 Knife4j 静态资源探测） */
    @ExceptionHandler(NoResourceFoundException.class)
    public void handleNoResourceFound(NoResourceFoundException ex, HttpServletResponse response) {
        log.debug("resource not found: {}", ex.getResourcePath());
        response.setStatus(HttpStatus.NOT_FOUND.value());
    }

    /** 兜底：未捕获系统异常 */
    @ExceptionHandler(Exception.class)
    public void handleException(Exception ex, HttpServletResponse response) throws IOException {
        log.error("unhandled exception", ex);
        write(response, ErrorCode.INTERNAL_ERROR.getHttpStatus(), Result.fail(ErrorCode.INTERNAL_ERROR));
    }

    /**
     * 业务码 → HTTP 状态码。{@link BusinessException} 只带 int code，故反查枚举；
     * 查不到即枚举外的自定义码，回落 200（与「未标注即 200」口径一致）。
     */
    private int httpStatusOf(int code) {
        for (ErrorCode c : ErrorCode.values()) {
            if (c.getCode() == code) {
                return c.getHttpStatus();
            }
        }
        return HttpStatus.OK.value();
    }

    /** 按错误码自带的 HTTP 状态写出 */
    private void writeWithCode(HttpServletResponse response, ErrorCode code, String message)
            throws IOException {
        write(response, code.getHttpStatus(), Result.fail(code.getCode(), message));
    }

    /** 直接写统一结构 JSON；响应已提交（如流式过程中出错）时不再写入 */
    private void write(HttpServletResponse response, int httpStatus, Result<Void> body)
            throws IOException {
        if (response.isCommitted()) {
            log.warn("response already committed, skip error body: code={}", body.getCode());
            return;
        }
        response.setStatus(httpStatus);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(objectMapper.writeValueAsString(body));
    }
}