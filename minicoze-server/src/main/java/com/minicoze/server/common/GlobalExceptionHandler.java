package com.minicoze.server.common;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.ConstraintViolationException;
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
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * 全局异常处理占位。
 * <p>参数校验异常：业务失败，HTTP 200 + code 40000。
 * <p>兜底异常：HTTP 500，body 仍为统一结构，code 50000。
 * <p>统一直接写响应体（不经内容协商）：SSE 接口的 Accept 只有 text/event-stream，
 * 若走 @ResponseBody 协商会二次失败并抛栈，这里显式写出 JSON 规避该问题。
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    private final ObjectMapper objectMapper;

    public GlobalExceptionHandler(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /** 业务异常：按错误码范围映射到对应 HTTP 状态 */
    @ExceptionHandler(ResultException.class)
    public void handleResultException(ResultException ex, HttpServletResponse response) throws IOException {
        log.warn("business exception: code={}, message={}", ex.getErrorCode().getCode(), ex.getMessage());
        HttpStatus status = resolveHttpStatus(ex.getErrorCode());
        write(response, status, Result.fail(ex.getErrorCode().getCode(), ex.getMessage()));
    }

    /** 根据错误码表决定 HTTP 状态：400/440 系业务错误默认 200，401/403/404/409/429/5xx 按 code 范围映射 */
    private HttpStatus resolveHttpStatus(ErrorCode errorCode) {
        int code = errorCode.getCode();
        if (code >= 40100 && code < 40200) {
            return HttpStatus.UNAUTHORIZED;
        }
        if (code >= 40300 && code < 40400) {
            return HttpStatus.FORBIDDEN;
        }
        if (code >= 40400 && code < 40500) {
            return HttpStatus.NOT_FOUND;
        }
        if (code >= 40900 && code < 41000) {
            return HttpStatus.CONFLICT;
        }
        if (code >= 42900 && code < 43000) {
            return HttpStatus.TOO_MANY_REQUESTS;
        }
        if (code >= 50000 && code < 50100) {
            return HttpStatus.INTERNAL_SERVER_ERROR;
        }
        if (code >= 50200 && code < 50300) {
            return HttpStatus.BAD_GATEWAY;
        }
        if (code >= 50400 && code < 50500) {
            return HttpStatus.GATEWAY_TIMEOUT;
        }
        return HttpStatus.OK;
    }

    /** @Valid 校验失败 */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public void handleMethodArgumentNotValid(MethodArgumentNotValidException ex,
                                             HttpServletResponse response) throws IOException {
        String detail = ex.getBindingResult().getFieldErrors().stream()
                .map(error -> error.getField() + ": " + error.getDefaultMessage())
                .collect(Collectors.joining("; "));
        write(response, HttpStatus.OK, Result.fail(ErrorCode.PARAM_INVALID.getCode(),
                detail.isEmpty() ? ErrorCode.PARAM_INVALID.getMessage() : detail));
    }

    /** 方法参数约束校验失败 */
    @ExceptionHandler(ConstraintViolationException.class)
    public void handleConstraintViolation(ConstraintViolationException ex,
                                          HttpServletResponse response) throws IOException {
        write(response, HttpStatus.OK,
                Result.fail(ErrorCode.PARAM_INVALID.getCode(), ex.getMessage()));
    }

    /** 请求体不可读（如 JSON 格式错误）：按参数问题处理，HTTP 200 + code 40000 */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public void handleMessageNotReadable(HttpMessageNotReadableException ex,
                                         HttpServletResponse response) throws IOException {
        log.warn("request body not readable: {}", ex.getMessage());
        write(response, HttpStatus.OK, Result.fail(ErrorCode.PARAM_INVALID));
    }

    /** Accept 头无法满足（406）：不写 body，且不计入兜底 500 */
    @ExceptionHandler(HttpMediaTypeNotAcceptableException.class)
    public void handleNotAcceptable(HttpMediaTypeNotAcceptableException ex,
                                    HttpServletResponse response) {
        log.warn("no acceptable representation: {}", ex.getMessage());
        response.setStatus(HttpStatus.NOT_ACCEPTABLE.value());
    }

    /** 请求方法不支持（405）：客户端错误，返回 405，不写 body、不计入兜底 500 */
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public void handleMethodNotSupported(HttpRequestMethodNotSupportedException ex,
                                         HttpServletResponse response) {
        log.warn("request method not supported: {}", ex.getMessage());
        response.setStatus(HttpStatus.METHOD_NOT_ALLOWED.value());
    }

    /** 路径/静态资源不存在（404）：返回统一结构 code=40400，避免被兜底改写成 500 */
    @ExceptionHandler(NoResourceFoundException.class)
    public void handleNoResourceFound(NoResourceFoundException ex, HttpServletResponse response) throws IOException {
        log.debug("resource not found: {}", ex.getResourcePath());
        write(response, HttpStatus.NOT_FOUND, Result.fail(ErrorCode.NOT_FOUND));
    }

    /** 兜底：未捕获系统异常 */
    @ExceptionHandler(Exception.class)
    public void handleException(Exception ex, HttpServletResponse response) throws IOException {
        log.error("unhandled exception", ex);
        write(response, HttpStatus.INTERNAL_SERVER_ERROR, Result.fail(ErrorCode.INTERNAL_ERROR));
    }

    /** 直接写统一结构 JSON；响应已提交（如流式过程中出错）时不再写入 */
    private void write(HttpServletResponse response, HttpStatus status, Result<Void> body)
            throws IOException {
        if (response.isCommitted()) {
            log.warn("response already committed, skip error body: code={}", body.getCode());
            return;
        }
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(objectMapper.writeValueAsString(body));
    }
}
