package com.minicoze.server.knowledge.config;

import com.minicoze.server.config.InternalTokenProperties;
import com.minicoze.server.config.TraceClientHttpInterceptor;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * 模型管理专用 HTTP 客户端。
 *
 * <p>不能复用 aiRestClient：后者 base-url 指向 Python AI 服务，模型管理是另一套服务。
 * 同样挂 TraceClientHttpInterceptor，出站自动注入 X-Trace-Id。
 *
 * <p>基础 D 落定 model 模块的 Service 接口后，RAG 优先改走其接口，删除本客户端。
 *
 * <p>⚠️ 临时：本类本属基础层 {@code config/}，暂寄在 RAG 模块下，后期迁出或清除。
 */
@Configuration
public class ModelHttpClientConfig {

    @Value("${minicoze.model.base-url}")
    private String baseUrl;

    @Value("${minicoze.model.connect-timeout-ms:3000}")
    private int connectTimeoutMs;

    @Value("${minicoze.model.read-timeout-ms:30000}")
    private int readTimeoutMs;

    @Bean
    public RestClient modelRestClient(InternalTokenProperties internalTokenProperties) {
        java.net.http.HttpClient jdkHttpClient = java.net.http.HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(connectTimeoutMs))
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(jdkHttpClient);
        requestFactory.setReadTimeout(Duration.ofMillis(readTimeoutMs));
        return RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(requestFactory)
                .requestInterceptor(new TraceClientHttpInterceptor(internalTokenProperties))
                .build();
    }
}