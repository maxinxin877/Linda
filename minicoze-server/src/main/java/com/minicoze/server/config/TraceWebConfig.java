package com.minicoze.server.config;

import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;

import com.minicoze.server.security.TraceIdFilter;

/**
 * {@link TraceIdFilter} 的注册处。
 *
 * <p><b>为什么在这里手动 new 而不是 {@code @Component}</b>：
 * Filter 类型的 Bean 会被 Servlet 容器自动注册一次，
 * 再叠加 {@code FilterRegistrationBean} 就会执行两遍 —— traceId 被重复绑定、
 * 且第一遍的 finally 会把第二遍刚绑的值清掉。这类 bug 表现为「偶发丢 traceId」，极难查。
 * 同一条约束见 {@code docs/08} §3；{@code JwtAuthenticationFilter} 也是同样处理。
 *
 * <p><b>order = -100</b>：必须早于 Spring Security 的认证过滤器，
 * 这样 401（未认证）场景的日志里也有 traceId。
 */
@Configuration
public class TraceWebConfig {

    /**
     * traceId 过滤器：order 早于 Security 链（默认 -100）。
     */
    @Bean
    public FilterRegistrationBean<TraceIdFilter> traceIdFilterRegistration() {
        FilterRegistrationBean<TraceIdFilter> registration = new FilterRegistrationBean<>();
        registration.setFilter(new TraceIdFilter());
        registration.addUrlPatterns("/*");
        registration.setName("traceIdFilter");
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 100);
        return registration;
    }
}