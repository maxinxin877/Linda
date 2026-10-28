package com.minicoze.server.common;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.common.model.BusinessException;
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

    /**
     * 业务异常。
     *
     * <p>🔴 <b>HTTP 状态码口径（E1，2026-10-27 拍板）</b>：只有<b>协议层</b>错误才用真状态码，
     * 业务层一律 200 + {@code code != 0}。
     * <ul>
     *   <li>{@code 40100} → HTTP 401、{@code 40300} → HTTP 403：与
     *       {@code RestAuthenticationEntryPoint} / {@code RestAccessDeniedHandler} /
     *       {@code InternalAuthFilter} 这些<b>不经过本类</b>的路径保持一致。同一个码在两条
     *       路径下返回不同 HTTP 状态，是联调时最难查的一类问题；</li>
     *   <li>其余（40000 / 40400 / 40901 / 40903 / 440xx …）→ <b>一律 200</b>。
     *       尤其 {@code 40400}：它在本模块承载「资源不属于当前用户」的语义（防止枚举他人
     *       会话 id），做成真 404 会让前端无法区分「路径不存在」与「无权访问」。</li>
     * </ul>
     *
     * <p>⚠️ 不要图省事改成 {@code ErrorCode.getHttpStatus()}：那会让 40400/40901/440xx
     * 一起变成真 404/409，等于单方面改掉 {@code docs/api.md} 已定的约定。
     */
    @ExceptionHandler(BusinessException.class)
    public void handleBusinessException(BusinessException ex, HttpServletResponse response) throws IOException {
        int code = ex.getCode();
        HttpStatus status;
        if (code == ErrorCode.UNAUTHORIZED.getCode()) {
            status = HttpStatus.UNAUTHORIZED;
        } else if (code == ErrorCode.FORBIDDEN.getCode()) {
            status = HttpStatus.FORBIDDEN;
        } else {
            status = HttpStatus.OK;
        }
        write(response, status, Result.fail(code, ex.getMessage()));
    }

    /** 2. @Valid 校验失败 */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public void handleMethodArgumentNotValid(MethodArgumentNotValidException ex,
                                             HttpServletResponse response) throws IOException {
        String detail = ex.getBindingResult().getFieldErrors().stream()
                .map(error -> error.getField() + ": " + error.getDefaultMessage())
                .collect(Collectors.joining("; "));
        write(response, HttpStatus.OK, Result.fail(ErrorCode.PARAM_INVALID.getCode(),
                detail.isEmpty() ? ErrorCode.PARAM_INVALID.getMessage() : detail));
    }

    /** 3. 方法参数约束校验失败 */
    @ExceptionHandler(ConstraintViolationException.class)
    public void handleConstraintViolation(ConstraintViolationException ex,
                                          HttpServletResponse response) throws IOException {
        write(response, HttpStatus.OK,
                Result.fail(ErrorCode.PARAM_INVALID.getCode(), ex.getMessage()));
    }

    /** 4. 请求体不可读（如 JSON 格式错误）：按参数问题处理 */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public void handleMessageNotReadable(HttpMessageNotReadableException ex,
                                         HttpServletResponse response) throws IOException {
        log.warn("request body not readable: {}", ex.getMessage());
        write(response, HttpStatus.OK, Result.fail(ErrorCode.PARAM_INVALID));
    }

/**
     * 路径 / 查询参数类型不匹配（如 {@code GET /api/models/abc}）。
     *
     * <p>属于参数问题，必须回 40000；不接这一条会落到兜底 {@code Exception} 变成 50000，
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

    /** 6. 请求方法不支持（405） */
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public void handleMethodNotSupported(HttpRequestMethodNotSupportedException ex,
                                         HttpServletResponse response) {
        log.warn("request method not supported: {}", ex.getMessage());
        response.setStatus(HttpStatus.METHOD_NOT_ALLOWED.value());
    }

    /** 7. 路径/静态资源不存在（404） */
    @ExceptionHandler(NoResourceFoundException.class)
    public void handleNoResourceFound(NoResourceFoundException ex, HttpServletResponse response) {
        log.debug("resource not found: {}", ex.getResourcePath());
        response.setStatus(HttpStatus.NOT_FOUND.value());
    }

    /** 8. 🌟 兜底：未捕获的系统异常 */
    @ExceptionHandler(Exception.class)
    public void handleException(Exception ex, HttpServletResponse response) throws IOException {
        log.error("unhandled exception", ex);
        write(response, HttpStatus.INTERNAL_SERVER_ERROR, Result.fail(ErrorCode.INTERNAL_ERROR));
    }

    /**
     * 按错误码 + 自定义消息写响应。
     *
     * <p>📌 2026-10-28 补齐：基础 D（陈睿）的 {@code handleTypeMismatch} 调用了本方法，
     * 但他是在自己分支的旧版 {@code GlobalExceptionHandler} 上写的，那时本方法存在；
     * 我方 E1（统一 HTTP 状态码口径，4699d21）重构后只留下底层 {@link #write}，
     * 合并时就成了「找不到符号」。
     *
     * <p>HTTP 状态取 {@code code.getHttpStatus()}——E1 之后错误码自带状态位，
     * 这里不能硬编码 {@code HttpStatus.OK}，否则又会退回「业务失败一律 200」的旧口径。
     * 🔴 {@code getHttpStatus()} 返回 {@code int} 而非 {@code HttpStatus}
     * （E1 改造后的签名），所以要包一层 {@code HttpStatus.valueOf}。
     */
    private void writeWithCode(HttpServletResponse response, ErrorCode code, String message)
            throws IOException {
        write(response, HttpStatus.valueOf(code.getHttpStatus()),
                Result.fail(code.getCode(), message));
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