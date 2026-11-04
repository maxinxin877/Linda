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
 * AI 服务 HTTP 客户端占位。同步用 RestClient，流式用 WebClient。
 *
 * base-url 一律从 AI_SERVICE_URL 注入且不含任何路径前缀，
 * 业务路径由代码内常量拼接，避免出现 {@code /ai/ai} 这类重复前缀。
 * 对外健康检查是 {@code /ai/health}（Nginx 只透出这一个精确路径）；
 * Java↔Python 内部调用走 {@link #AI_AGENT_RUN_PATH}，仅容器内网可达、不经 Nginx。
 */
@Configuration
public class HttpClientConfig {

    /**
     * 链路 B（Java↔Python）内部调用路径，Q1 已定稿。
     * 请求体 {@code AgentRuntimeContext}，响应为 NDJSON（一行一个事件）。
     */
    public static final String AI_AGENT_RUN_PATH = "/internal/agent/run";

    /** 与 {@code app/system/router.py} 的 prefix 对应。 */
    public static final String AI_HEALTH_PATH = "/ai/health";

    @Value("${minicoze.ai.base-url}")
    private String baseUrl;

    @Value("${minicoze.ai.connect-timeout-ms}")
    private int connectTimeoutMs;

    @Value("${minicoze.ai.read-timeout-ms}")
    private int readTimeoutMs;

    /**
     * 同步调用 Bean：超时来自 AI_CONNECT_TIMEOUT / AI_READ_TIMEOUT。
     * 🔑 已挂 {@link TraceClientHttpInterceptor}：出站自动注入
     * {@code X-Trace-Id} + {@code X-Service-Token}，并做响应侧读回比对。
     */
    @Bean
    public RestClient aiRestClient(InternalTokenProperties internalTokenProperties) {
        // 用 JDK HttpClient（写全限定名，避免与下方 reactor 的 HttpClient 冲突）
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

    /**
     * 流式调用 Bean：链路 B 用它消费 Python 返回的 NDJSON。
     * 🔑 已挂 {@link TraceWebClientFilter}：NDJSON 流式链路靠它透传 traceId。
     */
    @Bean
    public WebClient aiWebClient(InternalTokenProperties internalTokenProperties) {
        HttpClient httpClient = HttpClient.create()
                .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, connectTimeoutMs)
                .responseTimeout(Duration.ofMillis(readTimeoutMs));
        return WebClient.builder()
                .baseUrl(baseUrl)
                .clientConnector(new ReactorClientHttpConnector(httpClient))
                .filter(new TraceWebClientFilter(internalTokenProperties))
                .build();
    }

// 🔴 不要在这里再加 modelRestClient：knowledge 模块的 ModelHttpClientConfig
    //    已经声明了同名 Bean（带 model-service 超时 + 内部令牌拦截器）。
    //    两个同名 Bean 会让应用启动直接失败（BeanDefinitionOverrideException），
    //    而且两者语义不同：knowledge 侧要的是「调本工程的模型管理接口」，
    //    不是「调上游服务商」。
    //    合并 g-jiayuan 前这里曾有一个裸 modelRestClient（只给核心 A 的旧
    //    HTTP 模型客户端用），那个客户端是无引用死代码，已随本次合并一并删除。
    //    📌 2026-10-29 再合并 g-jiayuan：对方（39abfd8 起）也把这个 Bean 和
    //    modelBaseUrl 字段删掉了，与本注释结论一致，无需再改。
    //    📌 2026-11-03 合并 merge-preview：对方同样没有恢复该 Bean，结论不变。
}
