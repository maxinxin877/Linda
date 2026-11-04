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
 * <p>生产环境经 Nginx 同源访问时应收窄 allowlist 或直接关闭本配置。
 * <p>同时提供 {@link CorsConfigurationSource}：Spring Security 的 CORS 过滤器优先使用它，
 * 两个入口共用同一份来源配置，避免两边规则不一致。
 */
@Configuration
public class CorsConfig implements WebMvcConfigurer {

    @Value("${minicoze.cors.allowed-origins}")
    private String[] allowedOrigins;

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/**")
                .allowedOrigins(allowedOrigins)
                // ⚠️ PATCH 必须写：改 API Key 改名/改配额走 PATCH，
                //    漏了会被 CorsFilter 直接判 403 Invalid CORS request（看起来像权限问题，实际是配置）
                .allowedMethods("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS")
                .allowedHeaders("*")
                // 🔑 必须显式暴露：浏览器 JS 读不到未 expose 的自定义响应头，
                // 前端就无法从响应头取 traceId（body 里也有，但排障时抓包更直接）
                .exposedHeaders(TraceConstants.HEADER)
                .allowCredentials(false)
                .maxAge(3600);
    }

    /** 供 Spring Security 的 cors(withDefaults()) 使用 */
    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration configuration = new CorsConfiguration();
        configuration.setAllowedOrigins(List.of(allowedOrigins));
        configuration.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        configuration.setAllowedHeaders(List.of("*"));
        // 与 addCorsMappings 保持一致，否则两个入口规则不同
        configuration.setExposedHeaders(List.of(TraceConstants.HEADER));
        configuration.setAllowCredentials(false);
        configuration.setMaxAge(3600L);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", configuration);
        return source;
    }
}
