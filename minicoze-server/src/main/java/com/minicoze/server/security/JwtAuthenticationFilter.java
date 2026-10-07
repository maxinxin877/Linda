package com.minicoze.server.security;

import java.io.IOException;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.authentication.InsufficientAuthenticationException;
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
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * JWT 认证过滤器：解析 {@code Authorization: Bearer <token>} 并写入 SecurityContext。
 * <p>刻意**不**声明为 Spring Bean：Filter 类型的 Bean 会被 Servlet 容器再注册一次，导致执行两遍；
 * 这里由 SecurityConfig 手动实例化后加入安全过滤器链。
 * <p>令牌存在但无效/过期时立即返回 401（fail-fast），不降级为匿名继续执行。
 */
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(JwtAuthenticationFilter.class);

    private final JwtTokenProvider tokenProvider;
    private final JwtProperties properties;
    private final RestAuthenticationEntryPoint entryPoint;

    public JwtAuthenticationFilter(JwtTokenProvider tokenProvider,
                                   JwtProperties properties,
                                   RestAuthenticationEntryPoint entryPoint) {
        this.tokenProvider = tokenProvider;
        this.properties = properties;
        this.entryPoint = entryPoint;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String headerValue = request.getHeader(properties.getHeader());
        String prefix = properties.getPrefix() + " ";

        // 未携带令牌：交给后续授权规则（白名单放行；受保护路径由 EntryPoint 返回 401）
        if (headerValue == null || !headerValue.startsWith(prefix)) {
            filterChain.doFilter(request, response);
            return;
        }

        String token = headerValue.substring(prefix.length()).trim();
        try {
            Claims claims = tokenProvider.parseClaims(token);
            List<SimpleGrantedAuthority> authorities = rolesOf(claims);

            UsernamePasswordAuthenticationToken authentication =
                    new UsernamePasswordAuthenticationToken(claims.getSubject(), null, authorities);
            authentication.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
            SecurityContextHolder.getContext().setAuthentication(authentication);

            filterChain.doFilter(request, response);
        } catch (JwtException | IllegalArgumentException ex) {
            SecurityContextHolder.clearContext();
            log.debug("invalid jwt: {}", ex.getMessage());
            entryPoint.commence(request, response,
                    new InsufficientAuthenticationException("访问令牌无效或已过期", ex));
        }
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
