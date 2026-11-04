package com.minicoze.server.mock;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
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
 *
 * <p>🔴 <b>fail-fast：共享/生产环境不许开 mock</b>。mock 的路径是免鉴权的
 * （{@code permitAll}），一旦被带进共享环境，等于开了一条不校验令牌就能拿向量、
 * 拿模型目录的后门。因此构造器里直接检查环境标识：
 * {@code APP_ENV}（{@code minicoze.app-env}）或激活的 Spring profile 指向 prod 时<b>拒绝启动</b>；
 * 其它非本地环境（staging/uat 等）打<b>响亮的 WARN</b>提醒。
 */
@Configuration
@EnableWebSecurity
@ConditionalOnProperty(name = "minicoze.mock.model-service.enabled", havingValue = "true")
public class MockSecurityConfig {

    private static final Logger log = LoggerFactory.getLogger(MockSecurityConfig.class);

    /** 明确允许开 mock 的环境 */
    private static final List<String> LOCAL_ENVIRONMENTS = List.of("dev", "local", "test", "default");

    public MockSecurityConfig(Environment environment) {
        guardEnvironment(environment.getProperty("minicoze.app-env", "dev"),
                environment.getActiveProfiles());
    }

    /**
     * 环境守卫：prod 拒绝启动；非本地环境大声告警。
     *
     * <p>包级可见的静态方法，便于在<b>不起 Spring 上下文</b>的情况下直接断言守卫行为。
     *
     * @param appEnv  {@code minicoze.app-env}（即环境变量 {@code APP_ENV}）
     * @param profiles 激活的 Spring profile
     * @throws IllegalStateException 判定为生产环境时抛出（拒绝启动）
     */
    static void guardEnvironment(String appEnv, String[] profiles) {
        String[] safeProfiles = profiles == null ? new String[0] : profiles;
        String appEnvNormalized = appEnv == null ? "" : appEnv.trim().toLowerCase(Locale.ROOT);

        boolean prodProfile = Arrays.stream(safeProfiles)
                .anyMatch(profile -> profile != null
                        && profile.toLowerCase(Locale.ROOT).contains("prod"));
        if (appEnvNormalized.startsWith("prod") || prodProfile) {
            throw new IllegalStateException(
                    "生产环境禁止启用模型管理 mock（minicoze.mock.model-service.enabled=true）："
                            + "mock 路径免鉴权，带进共享环境等于开后门。APP_ENV=" + appEnv
                            + "，激活 profile=" + Arrays.toString(safeProfiles));
        }
        if (!LOCAL_ENVIRONMENTS.contains(appEnvNormalized)) {
            log.warn("‼️ [minicoze-server] 非本地环境（APP_ENV={}，profile={}）启用了模型管理 mock："
                    + "mock 路径 /mock-model-service/** 免鉴权，仅可用于本地联调，请勿对外暴露",
                    appEnv, Arrays.toString(safeProfiles));
        }
    }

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
