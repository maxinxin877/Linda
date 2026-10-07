package com.minicoze.server.config;

import io.netty.channel.ChannelOption;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.web.client.RestClient;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.netty.http.client.HttpClient;

/**
 * AI 服务 HTTP 客户端占位。
 * <p>同步用 RestClient，流式用 WebClient；基址一律从 AI_SERVICE_URL 注入，禁止硬编码。
 * <p>注意：base-url 不含 /ai，调用路径由代码内固定拼接（如 /ai/chat），避免出现 /ai/ai。
 */
@Configuration
public class HttpClientConfig {

    @Value("${minicoze.ai.base-url}")
    private String baseUrl;

    @Value("${minicoze.ai.connect-timeout-ms}")
    private int connectTimeoutMs;

    @Value("${minicoze.ai.read-timeout-ms}")
    private int readTimeoutMs;

    /** 同步调用占位 Bean：超时来自 AI_CONNECT_TIMEOUT / AI_READ_TIMEOUT */
    @Bean
    public RestClient aiRestClient() {
        // 用 JDK HttpClient（写全限定名，避免与下方 reactor 的 HttpClient 冲突）
        java.net.http.HttpClient jdkHttpClient = java.net.http.HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(connectTimeoutMs))
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(jdkHttpClient);
        requestFactory.setReadTimeout(Duration.ofMillis(readTimeoutMs));
        return RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(requestFactory)
                .build();
    }

    /** 流式调用占位 Bean：本阶段 /api/chat/stream 直接发固定事件序列，保持未使用状态 */
    @Bean
    public WebClient aiWebClient() {
        HttpClient httpClient = HttpClient.create()
                .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, connectTimeoutMs)
                .responseTimeout(Duration.ofMillis(readTimeoutMs));
        return WebClient.builder()
                .baseUrl(baseUrl)
                .clientConnector(new ReactorClientHttpConnector(httpClient))
                .build();
    }
}
