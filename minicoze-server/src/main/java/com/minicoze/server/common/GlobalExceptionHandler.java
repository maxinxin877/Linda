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
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * 全局异常处理。
 * 状态码取 ErrorCode.getHttpStatus()，不用「按 code 段推断」：新增码落在区间外时区间推断会
 * 静默变 200，字段漏了则编译不过。
 * 手写响应体而不走 @ResponseBody：SSE 接口的 Accept 只有 text/event-stream，
 * 走内容协商会二次失败并抛栈。
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    private final ObjectMapper objectMapper;

    public GlobalExceptionHandler(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /**
     * 业务异常。状态码按 ErrorCode 逐条取值：401xx→401、403xx→403、404xx→404、409xx→409、
     * 429xx→429、5xxxx→500/502/504，400xx 与 440xx 段仍是 200。
     * 改口径必须同步 docs/api.md 与前端 request.ts：后者原来只在 axios 成功分支读 body.code，
     * 业务码返真 4xx 后会跳失败分支，只拿到固定文案，后端的中文提示全丢。
     */
    @ExceptionHandler(BusinessException.class)
    public void handleBusinessException(BusinessException ex, HttpServletResponse response) throws IOException {
        int code = ex.getCode();

        // 正常路径带枚举对象，直接取状态位
        ErrorCode errorCode = ex.getErrorCode();
        if (errorCode == null) {
            // customCode 构造器没有枚举对象，按码值反查，否则同码会退成 200
            errorCode = ErrorCode.fromCode(code);
        }

        HttpStatus status;
        if (errorCode != null) {
            // resolve 遇到非法值返回 null，setStatus(null) 会 NPE，必须挡住
            status = HttpStatus.resolve(errorCode.getHttpStatus());
            if (status == null) {
                log.warn("ErrorCode {} 的 httpStatus={} 非法，兜底 200",
                        errorCode.name(), errorCode.getHttpStatus());
                status = HttpStatus.OK;
            }
        } else {
            status = HttpStatus.OK;
        }
        write(response, status, Result.fail(code, ex.getMessage()));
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

    /** 请求体不可读（如 JSON 格式错误），按参数问题处理 */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public void handleMessageNotReadable(HttpMessageNotReadableException ex,
                                         HttpServletResponse response) throws IOException {
        log.warn("request body not readable: {}", ex.getMessage());
        write(response, HttpStatus.OK, Result.fail(ErrorCode.PARAM_INVALID));
    }

    /**
     * 路径 / 查询参数类型不匹配（如 {@code GET /api/models/abc}）。
     *
     * 属于参数问题，必须回 40000；不接这一条会落到兜底 {@code Exception} 变成 50000，
     * 前端会误以为是服务端故障。
     */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public void handleTypeMismatch(MethodArgumentTypeMismatchException ex,
                                   HttpServletResponse response) throws IOException {
        log.warn("argument type mismatch: name={} value={}", ex.getName(), ex.getValue());
        writeWithCode(response, ErrorCode.PARAM_INVALID, "参数 " + ex.getName() + " 格式非法");
    }

    /** Accept 头无法满足（406）：不写 body，且不计入兜底 500 */
    @ExceptionHandler(HttpMediaTypeNotAcceptableException.class)
    public void handleNotAcceptable(HttpMediaTypeNotAcceptableException ex,
                                    HttpServletResponse response) {
        log.warn("no acceptable representation: {}", ex.getMessage());
        response.setStatus(HttpStatus.NOT_ACCEPTABLE.value());
    }

    /** 请求方法不支持（405） */
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public void handleMethodNotSupported(HttpRequestMethodNotSupportedException ex,
                                         HttpServletResponse response) {
        log.warn("request method not supported: {}", ex.getMessage());
        response.setStatus(HttpStatus.METHOD_NOT_ALLOWED.value());
    }

    /** 路径 / 静态资源不存在（404） */
    @ExceptionHandler(NoResourceFoundException.class)
    public void handleNoResourceFound(NoResourceFoundException ex, HttpServletResponse response) {
        log.debug("resource not found: {}", ex.getResourcePath());
        response.setStatus(HttpStatus.NOT_FOUND.value());
    }

    /** 兜底：未捕获的系统异常 */
    @ExceptionHandler(Exception.class)
    public void handleException(Exception ex, HttpServletResponse response) throws IOException {
        log.error("unhandled exception", ex);
        write(response, HttpStatus.INTERNAL_SERVER_ERROR, Result.fail(ErrorCode.INTERNAL_ERROR));
    }

    /**
     * 按错误码 + 自定义消息写响应。
     * 用 resolve 而不是 valueOf：valueOf 遇到未注册的码会抛 IllegalArgumentException，
     * 在异常处理链路里再抛会导致响应彻底空白。
     */
    private void writeWithCode(HttpServletResponse response, ErrorCode code, String message)
            throws IOException {
        HttpStatus status = HttpStatus.resolve(code.getHttpStatus());
        if (status == null) {
            log.warn("ErrorCode {} 的 httpStatus={} 非法，兜底 200", code.name(), code.getHttpStatus());
            status = HttpStatus.OK;
        }
        write(response, status, Result.fail(code.getCode(), message));
    }

    /** 直接写统一结构 JSON */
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