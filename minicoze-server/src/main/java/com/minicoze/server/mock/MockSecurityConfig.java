package com.minicoze.server.mock;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

/**
 * mock 服务专用的鉴权隔离链。
 *
 * <p>🔴 <b>不改动基础层 {@code config/SecurityConfig}</b>：那样等于把将来基础 D 的
 * 真实接口提前放进全局白名单。mock 自带一条只匹配 {@code /mock-model-service/**} 的链，
 * 靠 {@code @Order(1)} 排在基础链之前；基础链未声明 {@code @Order}，是最后兜底的那条，
 * 因此 mock 路径只走本链，其余路径行为完全不变。
 *
 * <p>本链不挂 {@code JwtAuthenticationFilter}：mock 是本地联调设施，
 * 加了反而要求联调方先拿令牌；{@code permitAll} 足够。
 *
 * <p>与基础层写法保持一致：无状态（{@code STATELESS}）、关 CSRF / HTTP Basic / 表单登录，
 * 并保留 CORS（浏览器直连联调时需要预检）。
 */
@Configuration
@EnableWebSecurity
@ConditionalOnProperty(name = "minicoze.mock.model-service.enabled", havingValue = "true")
public class MockSecurityConfig {

    @Bean
    @Order(1)
    public SecurityFilterChain mockModelServiceChain(HttpSecurity http) throws Exception {
        http.securityMatcher("/mock-model-service/**")
                .authorizeHttpRequests(registry -> registry.anyRequest().permitAll())
                .csrf(AbstractHttpConfigurer::disable)
                .cors(org.springframework.security.config.Customizer.withDefaults())
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .sessionManagement(session ->
                        session.sessionCreationPolicy(SessionCreationPolicy.STATELESS));
        return http.build();
    }
}
