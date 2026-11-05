package com.minicoze.server.openapi;


import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.Result;
import com.minicoze.server.openapi.entity.ApiCallLog;
import com.minicoze.server.openapi.service.ApiCallLogWriter;
import com.minicoze.server.openapi.service.ApiKeyRateLimiter;
import com.minicoze.server.security.TraceIdContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;


/**
 * API Key 域限流过滤器（核心 D）。
 *
 * <p>⚠️ <b>必须挂在 ApiKeyAuthFilter 之后</b>：身份与配额（qpsLimit/dailyLimit）由它绑定，
 * 顺序反了 ApiKeyContext 是 null，限流等于没开。
 *
 * <p>⚠️ <b>不声明为 Bean</b>：Filter Bean 会被 Servlet 容器再注册一次执行两遍，
 * 由 OpenApiSecurityConfig 手动 new（与 ApiKeyAuthFilter 同款）。
 *
 * <p>⚠️ 继承 OncePerRequestFilter，默认跳过 ASYNC 派发 —— SSE 收尾那次重入不会再被限一次。
 */
public class RateLimitFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(RateLimitFilter.class);

    private final ApiKeyRateLimiter apiKeyRateLimiter;
    private final ApiCallLogWriter apiCallLogWriter;
    private final ObjectMapper objectMapper;

    public RateLimitFilter(ApiKeyRateLimiter apiKeyRateLimiter,
                           ApiCallLogWriter apiCallLogWriter,
                           ObjectMapper objectMapper) {
        this.apiKeyRateLimiter = apiKeyRateLimiter;
        this.apiCallLogWriter = apiCallLogWriter;
        this.objectMapper = objectMapper;
    }

    // 与 ApiKeyAuthFilter / OpenApiSecurityConfig#securityMatcher 保持同一口径（不含 context-path）
    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        return !(path.startsWith("/v1/agents") || "/v1/usage".equals(path));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {

        ApiKeyContext.Identity identity = ApiKeyContext.current();
        if (identity == null) {
            // 兜底：正常走不到这里（本过滤器在鉴权之后），放行交给后面的逻辑报错
            filterChain.doFilter(request, response);
            return;
        }

        // ① QPS：纯内存，先查便宜的
        if (!apiKeyRateLimiter.tryAcquireQps(identity.apiKeyId(), identity.qpsLimit())) {
            // 滑动窗口只有 1 秒，1 秒后必然有名额
            reject(request, response, identity, "请求过于频繁（QPS 超限）", 1L);
            return;
        }

        // ② 日配额：查库计数
        if (apiKeyRateLimiter.isDailyQuotaExhausted(identity.apiKeyId(), identity.dailyLimit())) {
            // 日配额按自然日重置，告诉客户端「别现在重试」，直接等到次日零点
            reject(request, response, identity, "日调用量已用尽", secondsUntilTomorrow());
            return;
        }

        filterChain.doFilter(request, response);
    }

    /**
     * 拒绝：先记账，再写 429。
     * ⚠️ 顺序很重要 —— 写响应后再做任何事都可能因响应已提交而失败。
     *
     * @param retryAfterSeconds 建议客户端多少秒后重试，写进 {@code Retry-After} 头（RFC 6585）
     */
    private void reject(HttpServletRequest request, HttpServletResponse response,
                        ApiKeyContext.Identity identity, String message,
                        long retryAfterSeconds) throws IOException {

        long start = System.currentTimeMillis();
        String path = request.getRequestURI().substring(request.getContextPath().length());
        String traceId = TraceIdContext.get();

        String body = "{\"code\":42900,\"message\":\"请求过于频繁\"}";
        try {
            body = objectMapper.writeValueAsString(Result.fail(ErrorCode.RATE_LIMITED.getCode(), message));
        } catch (Exception ex) {
            log.warn("[rate-limit] serialize response failed, msg={}", ex.getMessage());
        }

        // 🔴 被拒的这单也要记账，但 error_code=42900 会被日配额计数排除，不占配额
        ApiCallLog row = new ApiCallLog();
        row.setRequestId(traceId);
        row.setTraceId(traceId);
        row.setApiKeyId(identity.apiKeyId());
        row.setUserId(identity.userId());
        row.setAgentId(parseAgentId(path));
        // ⚠️ 存完整 URI（含 context-path /api），与 ApiCallLogAspect 保持同一口径，
        //    否则同一个接口会出现 /v1/... 和 /api/v1/... 两种记录，按 endpoint 统计会裂开
        row.setEndpoint(request.getRequestURI());
        row.setMethod(request.getMethod());
        row.setResponseStatus(ErrorCode.RATE_LIMITED.getHttpStatus());
        row.setErrorCode(String.valueOf(ErrorCode.RATE_LIMITED.getCode()));
        row.setDurationMs((int) (System.currentTimeMillis() - start));
        row.setClientIp(request.getRemoteAddr());
        row.setUserAgent(request.getHeader("User-Agent"));
        row.setResponseBody(body);
        apiCallLogWriter.record(row);

        log.info("[rate-limit] rejected: apiKeyId={}, path={}, reason={}",
                identity.apiKeyId(), path, message);

        if (response.isCommitted()) {
            return;
        }
        response.setStatus(ErrorCode.RATE_LIMITED.getHttpStatus());
        // 告诉客户端多久之后可以重试（RFC 6585），SDK 与前端都靠它决定退避时长
        response.setHeader("Retry-After", String.valueOf(retryAfterSeconds));
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(body);
    }

    /**
     * 距次日零点还有多少秒。日配额按自然日重置，客户端拿到它就知道「现在重试没意义」。
     */
    private static long secondsUntilTomorrow() {
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime tomorrow = now.toLocalDate().plusDays(1).atStartOfDay();
        return Math.max(1L, Duration.between(now, tomorrow).getSeconds());
    }

    /**
     * /v1/agents/{agentId}/run|stream → 取 agentId；非数字返回 null，不在这里拦
     */
    private Long parseAgentId(String path) {
        String[] parts = path.split("/");
        if (parts.length > 3) {
            try {
                return Long.parseLong(parts[3]);
            } catch (NumberFormatException ignore) {
                // 忽略：agentId 合法性由业务层校验
            }
        }
        return null;
    }
}