package com.minicoze.server.common;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.common.exception.BusinessException;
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

    /** 路径/静态资源不存在（404）：返回 404，避免被兜底改写成 500（如接口文档静态资源探测） */
    @ExceptionHandler(NoResourceFoundException.class)
    public void handleNoResourceFound(NoResourceFoundException ex, HttpServletResponse response) {
        log.debug("resource not found: {}", ex.getResourcePath());
        response.setStatus(HttpStatus.NOT_FOUND.value());
    }

    /** 业务异常：Service 层语义化抛出的失败（HTTP 200 + code≠0，与骨架口径一致） */
    @ExceptionHandler(BusinessException.class)
    public void handleBusiness(BusinessException ex, HttpServletResponse response) throws IOException {
        // warn 而非 error：业务失败是预期内的分支，记 error 会把监控噪声放大
        log.warn("business exception: code={} message={}",
                ex.getCode(), ex.getMessage());
        write(response, HttpStatus.OK,
                Result.fail(ex.getCode(), ex.getMessage()));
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
