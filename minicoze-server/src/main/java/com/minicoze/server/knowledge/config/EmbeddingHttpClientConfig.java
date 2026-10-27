package com.minicoze.server.knowledge.config;

import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * 直连模型服务商的 HTTP 客户端。
 *
 * <p>🔴 <b>不复用 {@code modelRestClient}</b>：那个客户端挂着
 * {@code TraceClientHttpInterceptor}，出站会带 {@code X-Trace-Id} 与
 * {@code X-Service-Token}。直连的是第三方模型服务商，把内部服务令牌发出去
 * 等于把凭据泄露给外部，必须另起一个不带拦截器的客户端。
 *
 * <p>不设 baseUrl：服务商的地址由模型管理按模型配置下发，每个模型可能不同，
 * 由调用方拼完整 URL（{@code {baseUrl}/embeddings}）。
 *
 * <p>超时沿用 {@code minicoze.model-service.*} 两个键：与 ENV 兜底直连路径
 * 现有口径一致（见 {@code EnvEmbedder}），不再为同一种「连上游」新增配置键。
 */
@Configuration
public class EmbeddingHttpClientConfig {

    @Value("${minicoze.model-service.connect-timeout-ms:3000}")
    private int connectTimeoutMs;

    @Value("${minicoze.model-service.read-timeout-ms:30000}")
    private int readTimeoutMs;

    @Bean
    public RestClient embeddingRestClient() {
        java.net.http.HttpClient jdkHttpClient = java.net.http.HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(connectTimeoutMs))
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(jdkHttpClient);
        requestFactory.setReadTimeout(Duration.ofMillis(readTimeoutMs));
        return RestClient.builder().requestFactory(requestFactory).build();
    }
}
