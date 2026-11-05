package com.minicoze.server.openapi;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.common.ApiPathDomains;
import com.minicoze.server.config.SecurityProperties;
import com.minicoze.server.openapi.mapper.ApiKeyMapper;
import com.minicoze.server.openapi.service.ApiCallLogWriter;
import com.minicoze.server.openapi.service.ApiKeyRateLimiter;
import com.minicoze.server.openapi.util.ApiKeyUtil;
import com.minicoze.server.security.RestAuthenticationEntryPoint;
import jakarta.servlet.DispatcherType;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

/**
 * API Key 域的安全过滤链（核心 D 自有），见架构文档 §4.2 第 ② 步。
 *
 *  为什么单独一条链、而不是塞进 {@code SecurityConfig}：
 * 两个域的凭据来源完全不同（JWT 走 httpOnly Cookie，API Key 走 Authorization 头），
 * 塞在一起会让「谁先拦、谁排除」变成隐式规则，后面加限流拦截器必然打架。
 * 分开后两条链物理隔离，各自只匹配自己的路径前缀。
 *
 *  securityMatcher 里不要写 /api 前缀：
 * Spring Security 匹配的是去掉 context-path 之后的路径，
 * 写 /api/v1/agents/** 会永远匹配不上，请求直接落到下一条链被 JWT 拦成 401。
 *
 *  @Order(1) 必须写：SecurityConfig 那条链没写 @Order，
 * 默认优先级最低，所以本链会先匹配；不写的话两条链顺序不定。
 */
@Configuration
public class OpenApiSecurityConfig {

    /**
     * API Key 域路径。不含 context-path，与 application.yml 的白名单口径一致。
     *  一期只启用 agents，usage 路由本期不做，先占位。
     * 具体路径由 ApiPathDomains 统一定义：鉴权过滤器、限流过滤器、本链的 securityMatcher
     * 都用同一份判定，改路径只改一处。
     */
    private static final String[] API_KEY_PATHS = ApiPathDomains.API_KEY_ANT_PATTERNS;

    @Bean
    @Order(1)
    public SecurityFilterChain openApiSecurityFilterChain(HttpSecurity http,
                                                          SecurityProperties securityProperties,
                                                          ApiKeyMapper apiKeyMapper,
                                                          ApiKeyUtil apiKeyUtil,
                                                          ObjectMapper objectMapper,
                                                          RestAuthenticationEntryPoint authenticationEntryPoint, ApiKeyRateLimiter apiKeyRateLimiter,
                                                          ApiCallLogWriter apiCallLogWriter)
            throws Exception {

        // 手动 new，不声明为 Bean：Filter Bean 会被 Servlet 容器重复注册执行两遍
        ApiKeyAuthFilter apiKeyAuthFilter =
                new ApiKeyAuthFilter(apiKeyMapper, apiKeyUtil, objectMapper);

        // 限流过滤器：必须挂在鉴权之后（依赖 ApiKeyContext 里的 qpsLimit/dailyLimit）
        RateLimitFilter rateLimitFilter =
                new RateLimitFilter(apiKeyRateLimiter, apiCallLogWriter, objectMapper);


        http.securityMatcher(API_KEY_PATHS)
                .csrf(AbstractHttpConfigurer::disable)
                .cors(Customizer.withDefaults())
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .sessionManagement(session ->
                        session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .exceptionHandling(handler ->
                        handler.authenticationEntryPoint(authenticationEntryPoint));

        if (!securityProperties.isEnabled()) {
            // 鉴权总开关关闭：走放行，行为与 SecurityConfig 保持一致
            http.authorizeHttpRequests(registry -> registry.anyRequest().permitAll());
            return http.build();
        }

        //  ASYNC / ERROR 派发必须 permitAll，否则 SSE 收尾必炸：
        // SseEmitter 结束后 Tomcat 会再派发一次 ASYNC（同一个请求的内部重入，不是新请求），
        // 这条链会再跑一遍授权；而 ApiKeyAuthFilter 继承 OncePerRequestFilter，
        // 默认 shouldNotFilterAsyncDispatch()=true → 异步派发时跳过、SecurityContext 为空，
        // 于是 AuthorizationFilter 判未授权 → AccessDeniedException →
        // 此时响应早已提交，写不出 403，Tomcat 直接断连接：
        // 客户端表现为「数据全收到，但 chunked 终止块 0\r\n\r\n 缺失」，
        // curl 报 (18) transfer closed with outstanding read data remaining。
        // 日志里的证据：Unable to handle the Spring Security Exception because
        // the response is already committed / AccessDeniedException: Access Denied。
        // 安全上无风险：ASYNC/ERROR 都是容器针对同一请求的内部派发，外部无法直接触发。
        http.authorizeHttpRequests(registry -> registry
                        .dispatcherTypeMatchers(DispatcherType.ASYNC, DispatcherType.ERROR).permitAll()
                        .anyRequest().authenticated())
                .addFilterBefore(apiKeyAuthFilter, UsernamePasswordAuthenticationFilter.class)
                .addFilterAfter(rateLimitFilter, ApiKeyAuthFilter.class);

        return http.build();
    }
}
