package com.minicoze.server.config;

import java.time.Duration;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * 探活专用 HTTP 客户端。
 *
 * <p><b>为什么要单独一个 Bean</b>：探活要 10s 短超时（用户点了按钮在等），
 * 而业务调用（chat 流式 / embedding）用 25~60s。共用一个客户端必然二选一：
 * 要么探活等 60 秒，要么业务被 10 秒掐断。
 *
 * <p>与 {@code aiRestClient} 的区别：<b>不挂</b> {@link TraceClientHttpInterceptor}——
 * 那个拦截器会自动附加 {@code X-Service-Token}，而探活打的是<b>第三方上游</b>，
 * 把内部令牌发出去等于泄密。traceId 由 {@code ModelProbeServiceImpl#post} 手工带。
 */
@Configuration
public class ModelProbeClientConfig {

    @Bean("modelProbeRestClient")
    public RestClient modelProbeRestClient(ModelProperties properties) {
        java.net.http.HttpClient jdkHttpClient = java.net.http.HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(properties.getProbe().getConnectTimeoutMs()))
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(jdkHttpClient);
        requestFactory.setReadTimeout(Duration.ofMillis(properties.getProbe().getReadTimeoutMs()));
        return RestClient.builder()
                .requestFactory(requestFactory)
                .build();
    }
}
