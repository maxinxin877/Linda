package com.minicoze.server.security;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.Result;
import com.minicoze.server.common.constant.TraceConstants;
import com.minicoze.server.config.InternalTokenProperties;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * 内部通道鉴权：校验 {@code X-Service-Token}，仅对 {@code /internal/} 前缀生效。
 * 其余路径直接放行 —— 外部接口一律走 JWT。
 *
 * <p><b>为什么不用 JWT</b>：Python 是服务端组件，把 {@code JWT_SECRET} 扩散过去意味着一旦泄露
 * 即可伪造任意用户身份。内部通道用独立服务间令牌，爆炸半径被限制在「内部接口」这个更小的范围。
 *
 * <p>🔴 <b>必须排在 {@code JwtAuthenticationFilter} 之前</b>：内部调用不带 {@code Authorization}，
 * 否则会被安全链拦成 401。注册见 {@code InternalAuthFilterConfig}。
 *
 * <p>🔴 <b>令牌未配置 = 启动失败</b>（{@link InternalTokenProperties#validate}），
 * 绝不能「未配置则放行」—— 那等于把内部接口对全网敞开。
 *
 * <p><b>常量时间比对</b>：用 {@link MessageDigest#isEqual} 而非 {@code String#equals}，
 * 后者字符不同时提前返回，理论上可被逐字节爆破出令牌。
 *
 * <p>⚠️ <b>绝不声明为 {@code @Component}</b>（会被容器重复注册执行两遍）。
 */
public class InternalAuthFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(InternalAuthFilter.class);

    private final InternalTokenProperties properties;
    private final ObjectMapper objectMapper;

    public InternalAuthFilter(InternalTokenProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {

        if (!isInternalPath(request)) {
            filterChain.doFilter(request, response);
            return;
        }

        String provided = request.getHeader(TraceConstants.SERVICE_TOKEN_HEADER);
        if (!matches(provided)) {
            log.warn("[security] 内部通道鉴权失败 path={} remote={} provided={}",
                    request.getRequestURI(),
                    request.getRemoteAddr(),
                    provided == null ? "<缺失>" : "<已提供但不匹配>");
            writeUnauthorized(response);
            return;
        }

        log.debug("[security] 内部通道鉴权通过 path={} remote={}",
                request.getRequestURI(), request.getRemoteAddr());
        filterChain.doFilter(request, response);
    }

    /**
     * 是否内部路径。
     *
     * <p>🔴 <b>必须用 {@code getServletPath()}，不能用 {@code getRequestURI()}</b>：
     * 本项目 {@code context-path=/api}，而 {@code getRequestURI()} 返回<b>未剥离 context-path
     * 的完整 URI</b>（内部端点实为 {@code /api/internal/knowledge/retrieve}），
     * 用它判 {@code startsWith("/internal/")} <b>永远为 false</b> → 内部令牌校验被整段跳过，
     * {@code /internal/**} 对全网敞开。该缺陷已实测复现：无 token 与错 token 均能拿到反查出的 userId。
     *
     * <p>兜底：容器未正确分派时 {@code getServletPath()} 可能为空串，此时退回用
     * {@code getRequestURI()} 去掉 context-path 再判断 —— <b>宁可多判一次也不能漏判</b>。
     */
    private boolean isInternalPath(HttpServletRequest request) {
        String path = request.getServletPath();
        if (path != null && path.startsWith(TraceConstants.INTERNAL_PATH_PREFIX)) {
            return true;
        }
        String uri = request.getRequestURI();
        if (uri == null) {
            return false;
        }
        String contextPath = request.getContextPath();
        if (contextPath != null && !contextPath.isEmpty() && uri.startsWith(contextPath)) {
            uri = uri.substring(contextPath.length());
        }
        return uri.startsWith(TraceConstants.INTERNAL_PATH_PREFIX);
    }

    /** 常量时间比对，避免时序侧信道 */
    private boolean matches(String provided) {
        if (provided == null || provided.isBlank() || !properties.isConfigured()) {
            return false;
        }
        byte[] expected = properties.getToken().getBytes(StandardCharsets.UTF_8);
        byte[] actual = provided.getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(expected, actual);
    }

    /**
     * 手写 401 响应体。
     * <p>必须自己写：本过滤器不在 Spring Security 链上，不会触发
     * {@code RestAuthenticationEntryPoint}（项目也未实现 {@code ResponseBodyAdvice}）。
     */
    private void writeUnauthorized(HttpServletResponse response) throws IOException {
        if (response.isCommitted()) {
            return;
        }
        response.setStatus(HttpStatus.UNAUTHORIZED.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        // 刻意不打印令牌值本身，即便长度也只打「已提供但不匹配」
        response.getWriter().write(objectMapper.writeValueAsString(Result.fail(ErrorCode.UNAUTHORIZED)));
    }
}