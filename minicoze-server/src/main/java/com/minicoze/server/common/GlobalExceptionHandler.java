package com.minicoze.server.common;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.common.exception.BusinessException;
import jakarta.servlet.http.HttpServletRequest;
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
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * 全局异常处理。
 * 状态码取 ErrorCode.getHttpStatus()，不用「按 code 段推断」：新增码落在区间外时区间推断会
 * 静默变 200，字段漏了则编译不过。
 * 唯一例外是 API Key 域（对外开放面）：4xxxx 业务码必须落成真实 400，见 paramErrorStatus。
 * 手写响应体而不走 @ResponseBody：SSE 接口的 Accept 只有 text/event-stream，
 * 走内容协商会二次失败并抛栈。
 */
@SuppressWarnings("unused")
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    private final ObjectMapper objectMapper;

    public GlobalExceptionHandler(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /**
     * 业务异常。状态码按 ErrorCode 逐条取值，对外 API 的 4xxxx 再抬成 400。
     */
    @ExceptionHandler(BusinessException.class)
    public void handleBusinessException(BusinessException ex, HttpServletRequest request,
                                        HttpServletResponse response) throws IOException {
        int code = ex.getCode();

        // 正常路径带枚举对象，直接取状态位
        ErrorCode errorCode = ex.getErrorCode();
        if (errorCode == null) {
            // customCode 构造器没有枚举对象，按码值反查，否则同码会退成 200
            errorCode = ErrorCode.fromCode(code);
        }

        HttpStatus status;
        if (errorCode != null) {
            status = HttpStatus.resolve(errorCode.getHttpStatus());
            if (status == null) {
                log.warn("ErrorCode {} 的 httpStatus={} 非法，兜底 200", errorCode.name(), errorCode.getHttpStatus());
                status = HttpStatus.OK;
            }
        } else {
            status = HttpStatus.OK;
        }
        // 枚举声明的是 200 且码属 4xxxx 时，只有对外 API 需要抬成 400
        if (status == HttpStatus.OK) {
            status = paramErrorStatus(request, code);
        }
        write(response, status, Result.fail(code, ex.getMessage()));
    }

    /** @Valid 校验失败 */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public void handleMethodArgumentNotValid(MethodArgumentNotValidException ex, HttpServletRequest request,
                                             HttpServletResponse response) throws IOException {
        String detail = ex.getBindingResult().getFieldErrors().stream()
                .map(error -> error.getField() + ": " + error.getDefaultMessage())
                .collect(Collectors.joining("; "));
        write(response, paramErrorStatus(request, ErrorCode.PARAM_INVALID.getCode()),
                Result.fail(ErrorCode.PARAM_INVALID.getCode(),
                        detail.isEmpty() ? ErrorCode.PARAM_INVALID.getMessage() : detail));
    }

    /** 方法参数约束校验失败 */
    @ExceptionHandler(ConstraintViolationException.class)
    public void handleConstraintViolation(ConstraintViolationException ex, HttpServletRequest request,
                                          HttpServletResponse response) throws IOException {
        write(response, paramErrorStatus(request, ErrorCode.PARAM_INVALID.getCode()),
                Result.fail(ErrorCode.PARAM_INVALID.getCode(), ex.getMessage()));
    }

    /** 请求体不可读（如 JSON 格式错误），按参数问题处理 */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public void handleMessageNotReadable(HttpMessageNotReadableException ex, HttpServletRequest request,
                                         HttpServletResponse response) throws IOException {
        log.warn("request body not readable: {}", ex.getMessage());
        write(response, paramErrorStatus(request, ErrorCode.PARAM_INVALID.getCode()),
                Result.fail(ErrorCode.PARAM_INVALID));
    }

    /**
     * 路径 / 查询参数类型不匹配。
     * 属于参数问题，必须回 40000。
     */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public void handleTypeMismatch(MethodArgumentTypeMismatchException ex, HttpServletRequest request,
                                   HttpServletResponse response) throws IOException {
        log.warn("argument type mismatch: name={} value={}", ex.getName(), ex.getValue());
        writeWithCode(request, response, ErrorCode.PARAM_INVALID, "参数 " + ex.getName() + " 格式非法");
    }

    /** 必填请求参数缺失（如 /auth/oauth/callback 漏 provider）：客户端错误，不能落兜底 500 */
    @ExceptionHandler(MissingServletRequestParameterException.class)
    public void handleMissingParam(MissingServletRequestParameterException ex, HttpServletRequest request,
                                   HttpServletResponse response) throws IOException {
        log.warn("missing request parameter: {}", ex.getParameterName());
        writeWithCode(request, response, ErrorCode.PARAM_INVALID, "缺少必要参数: " + ex.getParameterName());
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

    /**
     * 客户端在响应写完之前就断开了。
     */
    @ExceptionHandler({IOException.class, AsyncRequestNotUsableException.class})
    public void handleClientAbort(Exception ex, HttpServletResponse response) {
        if (isClientAbort(ex)) {
            log.debug("client aborted before response completed: {}", ex.getMessage());
            return;
        }
        log.error("unhandled io exception", ex);
        if (!response.isCommitted()) {
            response.setStatus(HttpStatus.INTERNAL_SERVER_ERROR.value());
        }
    }

    /** 兜底：未捕获的系统异常 */
    @ExceptionHandler(Exception.class)
    public void handleException(Exception ex, HttpServletResponse response) throws IOException {
        log.error("unhandled exception", ex);
        write(response, HttpStatus.INTERNAL_SERVER_ERROR, Result.fail(ErrorCode.INTERNAL_ERROR));
    }

    /**
     * 判断异常是不是「客户端已断开」这一类。
     */
    private static boolean isClientAbort(Throwable ex) {
        for (Throwable t = ex; t != null; t = t.getCause()) {
            if (t instanceof AsyncRequestNotUsableException) {
                return true;
            }
            if (t.getClass().getName().endsWith("ClientAbortException")) {
                return true;
            }
            String msg = t.getMessage();
            if (msg != null
                    && (msg.contains("Connection reset by peer")
                    || msg.contains("Broken pipe")
                    || msg.contains("你的主机中的软件中止了一个已建立的连接")
                    || msg.contains("An established connection was aborted"))) {
                return true;
            }
            if (t == t.getCause()) {
                break;
            }
        }
        return false;
    }

    /**
     * 按错误码 + 自定义消息写响应。
     */
    private void writeWithCode(HttpServletRequest request, HttpServletResponse response,
                               ErrorCode code, String message) throws IOException {
        HttpStatus status = HttpStatus.resolve(code.getHttpStatus());
        if (status == null) {
            log.warn("ErrorCode {} 的 httpStatus={} 非法，兜底 200", code.name(), code.getHttpStatus());
            status = HttpStatus.OK;
        }
        if (status == HttpStatus.OK) {
            status = paramErrorStatus(request, code.getCode());
        }
        write(response, status, Result.fail(code.getCode(), message));
    }

    /**
     * 4xxxx 业务码的响应状态：内部接口维持 200，对外 API 抬成 400。
     *
     * 内部接口按项目约定用 body.code 区分业务失败（前端 unwrap 已按此实现），
     * 一旦改成 4xx，前端错误拦截器会走另一条路径，instanceof ApiError 的分支全部失效。
     * 对外 API 相反：网关、APM、Nginx 只看状态码，参数错误返回 200 会被统计成成功，
     * 付费方看到的成功率永远是 100%，且 OpenAPI 契约里 401/404/429/502 都用真实码，
     * 唯独参数错误藏在 200 里，客户端无法用一套逻辑判断。
     * 分档跟着认证域走，域边界见 ApiPathDomains。
     */
    private HttpStatus paramErrorStatus(HttpServletRequest request, int code) {
        // 只抬 4xxxx 这一段：5xxxx 与 3xxxx 的枚举本身已经声明了真实状态码，不该被这里覆盖
        if (code < 40000 || code >= 50000) {
            return HttpStatus.OK;
        }
        return ApiPathDomains.isApiKeyDomain(request) ? HttpStatus.BAD_REQUEST : HttpStatus.OK;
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