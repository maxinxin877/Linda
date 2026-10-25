package com.minicoze.server.config;

import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.security.InternalAuthFilter;

/**
 * {@link InternalAuthFilter} 的注册处。
 *
 * <p>与 {@link TraceWebConfig} 同理：<b>手动 new，不声明 {@code @Component}</b>，
 * 避免 Servlet 容器重复注册执行两遍。
 *
 * <p><b>order 必须在 {@code JwtAuthenticationFilter} 之前</b>：
 * 内部调用不带 {@code Authorization}，若先走 JWT 链会被拦成 401。
 * 这里用 {@code SecurityProperties.DEFAULT_FILTER_ORDER - 10}
 * （即 -110），确保早于安全链（-100）与 TraceIdFilter 之后。
 *
 * <p>⚠️ 更严格的做法是把本过滤器放进 Security 过滤器链
 * （{@code addFilterBefore(internalAuthFilter, JwtAuthenticationFilter.class)}），
 * 这样 {@code SecurityConfig#permitAll} 的开关能一并生效。
 * 当前走独立注册是因为内部路径与业务路径白名单正交、且 {@code /internal/**}
 * 永远不进入对外契约；后续若需要统一在链内控制，再迁移不迟。
 */
@Configuration
public class InternalAuthFilterConfig {

    @Bean
    public FilterRegistrationBean<InternalAuthFilter> internalAuthFilterRegistration(
            InternalTokenProperties internalTokenProperties,
            ObjectMapper objectMapper) {
        FilterRegistrationBean<InternalAuthFilter> registration = new FilterRegistrationBean<>();
        registration.setFilter(new InternalAuthFilter(internalTokenProperties, objectMapper));
        registration.addUrlPatterns("/*");
        registration.setName("internalAuthFilter");
        // 早于 Security 链（默认 -100）；TraceIdFilter 是 HIGHEST+100，更早
        registration.setOrder(-110);
        return registration;
    }
}