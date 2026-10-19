package com.minicoze.server.config;

import java.io.IOException;

import org.springframework.http.HttpRequest;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;

import com.minicoze.server.common.constant.TraceConstants;
import com.minicoze.server.security.TraceIdContext;

/**
 * {@code RestClient} / {@code RestTemplate} 的出站 traceId 注入。
 *
 * <p>挂在 {@code HttpClientConfig#aiRestClient} 上（见该类的 {@code aiRestClient()}）。
 *
 * <p><b>为什么出站还要再注入一次</b>：入站 {@code TraceIdFilter} 绑的是<b>当前线程</b>的
 * ThreadLocal，出站可能是异步线程，中间还隔着业务代码。出站从 ThreadLocal 现取最不容易错。
 *
 * <p><b>⚠️ 两条硬规则</b>：
 * <ul>
 *   <li>只在<b>出站</b>注入。响应侧只做「读回比对」，绝不覆盖下游返回的 header
 *       —— 否则会掩盖下游 traceId 断链的问题；</li>
 *   <li>调用方已显式设置过该头时<b>不覆盖</b>，尊重显式意图。</li>
 * </ul>
 *
 * <p>流式场景（NDJSON）请用 {@link TraceWebClientFilter}，不是这个。
 */
public class TraceClientHttpInterceptor implements ClientHttpRequestInterceptor {

    private final InternalTokenProperties internalTokenProperties;

    public TraceClientHttpInterceptor(InternalTokenProperties internalTokenProperties) {
        this.internalTokenProperties = internalTokenProperties;
    }

    @Override
    public ClientHttpResponse intercept(HttpRequest request, byte[] body,
                                         ClientHttpRequestExecution execution) throws IOException {
        injectHeaders(request);
        ClientHttpResponse response = execution.execute(request, body);
        verifyReturned(request, response);
        return response;
    }

    /** 注入 X-Trace-Id 与 X-Service-Token（已存在则不覆盖） */
    private void injectHeaders(HttpRequest request) {
        if (!request.getHeaders().containsKey(TraceConstants.HEADER)) {
            String traceId = TraceIdContext.get();
            if (traceId != null) {
                request.getHeaders().set(TraceConstants.HEADER, traceId);
            }
        }
        if (internalTokenProperties.isConfigured()
                && !request.getHeaders().containsKey(TraceConstants.SERVICE_TOKEN_HEADER)) {
            request.getHeaders().set(TraceConstants.SERVICE_TOKEN_HEADER,
                    internalTokenProperties.getToken());
        }
    }

    /**
     * 响应侧读回比对：下游返回的 traceId 应与本地一致。
     * <p>不一致只记 WARN 不抛异常 —— 本地直连调试时下游可能是裸服务，没有 traceId 属正常。
     */
    private void verifyReturned(HttpRequest request, ClientHttpResponse response) {
        String local = TraceIdContext.get();
        if (local == null) {
            return;
        }
        String remote = response.getHeaders().getFirst(TraceConstants.HEADER);
        if (remote != null && !local.equals(remote)) {
            org.slf4j.LoggerFactory.getLogger(TraceClientHttpInterceptor.class)
                    .warn("[trace] 出站 traceId 不一致！local={} remote={} url={}",
                            local, remote, request.getURI());
        }
    }
}