package com.minicoze.server.config;

import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import com.minicoze.server.common.constant.TraceConstants;

/**
 * 最小 CORS 配置占位：允许来源由 CORS_ALLOWED_ORIGINS 注入，默认 http://localhost:3000。
 * 生产环境经 Nginx 同源访问时应收窄 allowlist 或直接关闭本配置。
 * 同时提供 {@link CorsConfigurationSource}：Spring Security 的 CORS 过滤器优先使用它，
 * 两个入口共用同一份来源配置，避免两边规则不一致。
 */
@Configuration
public class CorsConfig implements WebMvcConfigurer {

    /**
     * 🔑 允许的 HTTP 方法白名单。
     *
     * <p>两份配置（MVC 的 {@code addCorsMappings} 与 Spring Security 的
     * {@code CorsConfigurationSource}）必须用<b>同一份</b>列表 ——
     * Spring 的 CORS 处理器遇到不在白名单里的方法会直接返回 403 且不进入业务逻辑，
     * 表现为「接口在 curl 下正常、在浏览器里 403」，排查成本极高。
     *
     * <p>新增任何 HTTP 方法（PATCH 等）都必须同步加到这一个列表里。
     */
    private static final String[] ALLOWED_METHODS =
            {"GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"};

    @Value("${minicoze.cors.allowed-origins}")
    private String[] allowedOrigins;

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/**")
                .allowedOrigins(allowedOrigins)
                .allowedMethods(ALLOWED_METHODS)
                .allowedHeaders("*")
                // 🔑 必须显式暴露：浏览器 JS 读不到未 expose 的自定义响应头，
                // 前端就无法从响应头取 traceId（body 里也有，但排障时抓包更直接）
                .exposedHeaders(TraceConstants.HEADER)
                // 前端 axios 是 withCredentials: true，这里必须同步 true：
                // 带凭据的跨源响应要求 Allow-Credentials: true + Allow-Origin 为具体源（不能是 *），
                // 否则浏览器直接丢弃响应——表现为「后端日志 200、前端报 CORS」
                .allowCredentials(true)
                .maxAge(3600);
    }

    /** 供 Spring Security 的 cors(withDefaults()) 使用 */
    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration configuration = new CorsConfiguration();
        configuration.setAllowedOrigins(List.of(allowedOrigins));
        configuration.setAllowedMethods(List.of(ALLOWED_METHODS));
        configuration.setAllowedHeaders(List.of("*"));
        // 与 addCorsMappings 保持一致，否则两个入口规则不同
        configuration.setExposedHeaders(List.of(TraceConstants.HEADER));
        // ⚠️ 开启凭据后 CORS_ALLOWED_ORIGINS 不能再写 *（Spring 会直接拒绝跨源请求）；
        //    生产经 Nginx 同源访问时，应收窄来源或整体关闭这段 CORS 配置
        configuration.setAllowCredentials(true);
        configuration.setMaxAge(3600L);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", configuration);
        return source;
    }
}
