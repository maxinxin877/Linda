package com.minicoze.server.security;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.web.filter.OncePerRequestFilter;

import com.minicoze.server.auth.service.UserService;
import com.minicoze.server.common.constant.TraceConstants;
import com.minicoze.server.config.InternalTokenProperties;
import com.minicoze.server.config.JwtProperties;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * 认证过滤器，两条独立通道：
 *
 * 用户：access_token Cookie 或 Authorization: Bearer → principal 为 userId
 * 内部服务：X-Service-Token 头 → principal 为 {@link #SERVICE_PRINCIPAL}
 *
 * 内部调用刻意不传用户 JWT：若透传，Python 被注入攻击后就能以用户身份越权。
 *
 * 不声明为 Bean：Filter Bean 会被容器重复注册执行两遍，由 SecurityConfig 手动 new。
 */
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(JwtAuthenticationFilter.class);

    public static final String ACCESS_TOKEN_COOKIE = "access_token";

    /**
     * 内部服务的 principal。刻意不用数字：内部调用本就没有用户身份
     * （靠 traceId 反查），用不可解析的值，误当 userId 用时立即抛异常暴露问题。
     */
    public static final String SERVICE_PRINCIPAL = "service:internal";

    private static final String ROLE_SERVICE = "ROLE_INTERNAL_SERVICE";
    private final JwtTokenProvider tokenProvider;
    private final JwtProperties properties;
    private final InternalTokenProperties internalTokenProperties;
    private final UserService userService;

    public JwtAuthenticationFilter(JwtTokenProvider tokenProvider,
                                   JwtProperties properties,
                                   InternalTokenProperties internalTokenProperties,
                                   UserService userService) {
        this.tokenProvider = tokenProvider;
        this.properties = properties;
        this.internalTokenProperties = internalTokenProperties;
        this.userService = userService;
    }

    /**
     * 必须在【异步派发】时也重新认证（返回 false）。
     *
     * OncePerRequestFilter 默认在异步派发时不再执行过滤器，而 SSE 恰恰依赖异步
     * 派发；本项目 STATELESS + Spring Security 6 默认 NullSecurityContextRepository
     * ——SecurityContext 从不保存，第二次派发时上下文为空，
     * AuthorizationFilter 判「未认证」直接 403/401。
     *
     * 现象：SSE 帧都推完了（前端看着正常），但服务端日志一片 ERROR、连接被异常
     * 中断——典型的「功能对、日志炸」。解法就是让过滤器在异步派发时再跑一遍
     * （令牌来自 Cookie 或请求头，异步派发时依然带着）。
     *
     * {@link #shouldNotFilterErrorDispatch()} 保持默认（true）——
     * 错误派发不需要重新认证。
     */
    @Override
    protected boolean shouldNotFilterAsyncDispatch() {
        return false;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        // 内部通道优先：即使带了用户 JWT 也按服务身份处理，
        // 否则「有效用户令牌 + 错服务令牌」会因前者而被放行
        if (authenticateInternal(request)) {
            filterChain.doFilter(request, response);
            return;
        }

        String token = resolveUserToken(request);
        if (token == null || token.isBlank()) {
            filterChain.doFilter(request, response);
            return;
        }

        try {
            Claims claims = tokenProvider.parseClaims(token);
            // 必须校验 type，防止 refresh token 被当 access 用
            if (!"access".equals(claims.get("type"))) {
                throw new JwtException("令牌类型不匹配");
            }
            // 令牌版本比对：改密后库里 token_version 已自增，手上那张还没过期的 access 立即失效
            //（报告 P2 3.3）。无状态 JWT 换不来「改密即吊销」，本项目没有 Redis，
            // 代价是每个带令牌的请求多一次主键单列查询。
            // 注意：本次改造之前签发、不带 tv 声明的令牌会在这里一律判失效，属预期的全员重新登录一次。
            Long tokenVersion = claims.get("tv", Long.class);
            if (tokenVersion == null
                    || !tokenVersion.equals(userService.tokenVersionOf(Long.valueOf(claims.getSubject())))) {
                throw new JwtException("令牌版本已失效");
            }
            // principal = sub = userId。取用请走 CurrentUserHolder.requireUserId()
            var authentication = new UsernamePasswordAuthenticationToken(
                    claims.getSubject(), null, rolesOf(claims));
            authentication.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
            SecurityContextHolder.getContext().setAuthentication(authentication);
            filterChain.doFilter(request, response);
        } catch (JwtException | IllegalArgumentException ex) {
            // 令牌无效时清空上下文继续，让白名单接口（如 /auth/logout）带过期token 也能执行；
            // 受保护路径没有认证信息，由 EntryPoint 统一返回 401
            SecurityContextHolder.clearContext();
            log.debug("invalid jwt, continue filter chain: {}", ex.getMessage());
            filterChain.doFilter(request, response);
        }
    }

    /** 内部令牌校验；通过则建立服务身份。令牌不匹配返回 false，交由Security 链返回 401 */
    private boolean authenticateInternal(HttpServletRequest request) {
        String provided = request.getHeader(TraceConstants.SERVICE_TOKEN_HEADER);
        if (provided == null || provided.isBlank()) {
            return false;
        }
        if (!internalMatches(provided)) {
            // 不降级为匿名，否则「令牌错了」与「没带令牌」表现相同，无法排查
            log.warn("[security] 内部令牌不匹配 path={} remote={}",
                    request.getRequestURI(), request.getRemoteAddr());
            return false;
        }

        var authentication = new UsernamePasswordAuthenticationToken(
                SERVICE_PRINCIPAL, null, List.of(new SimpleGrantedAuthority(ROLE_SERVICE)));
        authentication.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
        SecurityContextHolder.getContext().setAuthentication(authentication);
        return true;
    }

    /**
     * 常量时间比较。equals 逐字节短路，攻击者可据耗时逐位爆破令牌 ——
     * 内部令牌是 /internal/** 的唯一防线。
     */
    private boolean internalMatches(String provided) {
        if (!internalTokenProperties.isConfigured()) {
            // 双保险：万一配置校验被绕过，也不能变成放行
            log.error("[security] 内部令牌未配置，拒绝所有内部通道请求");
            return false;
        }
        return MessageDigest.isEqual(
                provided.getBytes(StandardCharsets.UTF_8),
                internalTokenProperties.getToken().getBytes(StandardCharsets.UTF_8));
    }

    /** 用户令牌来源：先 Cookie，再 Authorization 头 */
    private String resolveUserToken(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies != null) {
            for (Cookie cookie : cookies) {
                if (ACCESS_TOKEN_COOKIE.equals(cookie.getName())) {
                    return cookie.getValue();
                }
            }
        }
        String headerValue = request.getHeader(properties.getHeader());
        String prefix = properties.getPrefix() + " ";
        if (headerValue != null && headerValue.startsWith(prefix)) {
            return headerValue.substring(prefix.length()).trim();
        }
        return null;
    }

    /** 从 roles 还原权限；无声明时给最小权限 */
    private List<SimpleGrantedAuthority> rolesOf(Claims claims) {
        Object roles = claims.get("roles");
        if (roles instanceof List<?> list && !list.isEmpty()) {
            return list.stream().map(String::valueOf).map(SimpleGrantedAuthority::new).toList();
        }
        return List.of(new SimpleGrantedAuthority("ROLE_USER"));
    }
}
