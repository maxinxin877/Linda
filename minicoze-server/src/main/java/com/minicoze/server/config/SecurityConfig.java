package com.minicoze.server.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

import com.minicoze.server.auth.service.UserService;
import com.minicoze.server.security.JwtAuthenticationFilter;
import com.minicoze.server.security.JwtTokenProvider;
import com.minicoze.server.security.PathAwareFrameOptionsHeaderWriter;
import com.minicoze.server.security.RestAccessDeniedHandler;
import com.minicoze.server.security.RestAuthenticationEntryPoint;

/**
 * 鉴权配置：无状态 JWT（不使用 Session / 表单登录 / HTTP Basic）。
 * 白名单来自 minicoze.security.permit-all，路径**不含** context-path(/api) 前缀。
 * 认证失败返回 HTTP 401、授权失败返回 HTTP 403，响应体仍是统一结构（code 40100 / 40300）。
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity
@EnableConfigurationProperties({JwtProperties.class, SecurityProperties.class, OAuthProperties.class,
        LoginRateLimitProperties.class})
public class SecurityConfig {

    private static final Logger log = LoggerFactory.getLogger(SecurityConfig.class);

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http,
                                                   SecurityProperties securityProperties,
                                                   JwtTokenProvider tokenProvider,
                                                   JwtProperties jwtProperties,
                                                   InternalTokenProperties internalTokenProperties,
                                                   RestAuthenticationEntryPoint authenticationEntryPoint,
                                                   RestAccessDeniedHandler accessDeniedHandler,
                                                   UserService userService) throws Exception {
        // 手动实例化：Filter 若声明为 Bean 会被 Servlet 容器再注册一次，导致过滤器执行两遍
        JwtAuthenticationFilter jwtAuthenticationFilter =
                new JwtAuthenticationFilter(tokenProvider, jwtProperties, internalTokenProperties, userService);

        http.csrf(AbstractHttpConfigurer::disable)
                .cors(Customizer.withDefaults())
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .headers(headers -> headers
                        // 默认的 frameOptions writer 只写死 DENY，路径级的放开做不到；
                        // 所以关掉它，改由自定义 writer 按路径写（SAMEORIGIN / DENY）。
                        .frameOptions(frame -> frame.disable())
                        .addHeaderWriter(new PathAwareFrameOptionsHeaderWriter()))
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS));

        if (!securityProperties.isEnabled()) {
            // 总开关关闭：所有接口放行，仅限联调/压测使用。
            // 过滤器仍要挂上——放行不等于免解析，/auth/me 取的是 SecurityContext 里的 userId，
            // 不挂过滤器时它恒抛 40100，联调模式下前端登录后也进不去 /app
            log.warn("[minicoze-server] AUTH_ENABLED=false，接口鉴权已关闭（所有接口放行，但仍解析令牌）");
            http.authorizeHttpRequests(registry -> registry.anyRequest().permitAll())
                    .addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class);
            return http.build();
        }

        String[] permitAll = securityProperties.getPermitAll().toArray(String[]::new);
        http.authorizeHttpRequests(registry -> registry
                        .requestMatchers(permitAll).permitAll()
                        .anyRequest().authenticated())
                .exceptionHandling(handler -> handler
                        .authenticationEntryPoint(authenticationEntryPoint)
                        .accessDeniedHandler(accessDeniedHandler))
                .addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class);

        log.info("[minicoze-server] 接口鉴权已开启，免鉴权白名单 {} 条", permitAll.length);
        return http.build();
    }
}
