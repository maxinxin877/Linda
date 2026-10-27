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
 * 同样挂 TraceClientHttpInterceptor，出站自动注入 X-Trace-Id 与 X-Service-Token。
 *
 * <p>🔴 <b>模型目录已不走这里</b>：目录改为进程内调用基础 D 的 Service
 * （{@code ModelManagementCatalogProvider}）。本客户端现在只服务 ENV 兜底向量化
 * —— {@code EnvEmbedder} 复用它的超时设置与连接池，再把 base-url 换成 ENV 上游。
 *
 * <p>⚠️ 临时：本类本属基础层 {@code config/}，暂寄在 RAG 模块下，后期迁出或清除。
 */
@Configuration
public class ModelHttpClientConfig {

    @Value("${minicoze.model-service.base-url}")
    private String baseUrl;

    @Value("${minicoze.model-service.connect-timeout-ms:3000}")
    private int connectTimeoutMs;

    @Value("${minicoze.model-service.read-timeout-ms:30000}")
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