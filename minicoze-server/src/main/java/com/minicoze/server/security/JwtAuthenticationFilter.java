package com.minicoze.server.security;

import java.io.IOException;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.web.filter.OncePerRequestFilter;

import com.minicoze.server.config.JwtProperties;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * JWT 认证过滤器：优先从 httpOnly Cookie 读取 access_token，其次解析 Authorization: Bearer <token>。
 * <p>刻意**不**声明为 Spring Bean：Filter 类型的 Bean 会被 Servlet 容器再注册一次，导致执行两遍；
 * 这里由 SecurityConfig 手动实例化后加入安全过滤器链。
 * <p>令牌无效/过期时只清空上下文并继续过滤器链；受保护路径由 Spring Security 统一返回 401。
 */
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(JwtAuthenticationFilter.class);

    public static final String ACCESS_TOKEN_COOKIE = "access_token";

    private final JwtTokenProvider tokenProvider;
    private final JwtProperties properties;

    public JwtAuthenticationFilter(JwtTokenProvider tokenProvider, JwtProperties properties) {
        this.tokenProvider = tokenProvider;
        this.properties = properties;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String token = resolveToken(request);

        // 未携带令牌：交给后续授权规则（白名单放行；受保护路径由 EntryPoint 返回 401）
        if (token == null || token.isBlank()) {
            filterChain.doFilter(request, response);
            return;
        }

        try {
            Claims claims = tokenProvider.parseClaims(token);
            // 访问令牌必须是 access 类型
            if (!"access".equals(claims.get("type"))) {
                throw new JwtException("令牌类型不匹配");
            }
            List<SimpleGrantedAuthority> authorities = rolesOf(claims);

            UsernamePasswordAuthenticationToken authentication =
                    new UsernamePasswordAuthenticationToken(claims.getSubject(), null, authorities);
            authentication.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
            SecurityContextHolder.getContext().setAuthentication(authentication);

            filterChain.doFilter(request, response);
        } catch (JwtException | IllegalArgumentException ex) {
            // 令牌存在但无效/过期时，只清空上下文并继续交给后续过滤器。
            // 这样白名单接口（如 /auth/logout）即使带着过期 token 也能正常执行；
            // 受保护接口没有有效认证信息，Spring Security 的 EntryPoint 会统一返回 401。
            SecurityContextHolder.clearContext();
            log.debug("invalid jwt, continue filter chain: {}", ex.getMessage());
            filterChain.doFilter(request, response);
        }
    }

    /** 解析令牌：先读 Cookie，再读 Authorization 头 */
    private String resolveToken(HttpServletRequest request) {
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

    /** 从 roles 声明还原权限；无声明时给最小权限 */
    private List<SimpleGrantedAuthority> rolesOf(Claims claims) {
        Object roles = claims.get("roles");
        if (roles instanceof List<?> list && !list.isEmpty()) {
            return list.stream()
                    .map(String::valueOf)
                    .map(SimpleGrantedAuthority::new)
                    .toList();
        }
        return List.of(new SimpleGrantedAuthority("ROLE_USER"));
    }
}
