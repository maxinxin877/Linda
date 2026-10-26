package com.minicoze.server.config;

import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFilterFunction;
import org.springframework.web.reactive.function.client.ExchangeFunction;
import org.springframework.web.reactive.function.client.WebClient;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.minicoze.server.common.constant.TraceConstants;
import com.minicoze.server.security.TraceIdContext;

import reactor.core.publisher.Mono;

/**
 * {@link WebClient} 的出站 traceId 注入（流式链路 B 用这个）。
 *
 * <p>Java↔Python 的 NDJSON 流式调用走 {@code aiWebClient}，必须挂这个 Filter，
 * 否则 Python 侧 {@code core/trace.py} 收到的 {@code X-Trace-Id} 为空，
 * 只会 WARN 并让检索降级 —— <b>链路就此断掉且日志里看得出是「缺失」而非「正常无值」</b>。
 *
 * <p><b>⚠️ 响应侧比对只对非流式响应有效</b>：流式响应的 body 尚未消费时
 * {@code ClientResponse} 的 header 可读，但读 body 会阻塞；
 * 因此这里只在<b>响应头层面</b>比对，不触碰 body。
 */
public class TraceWebClientFilter implements ExchangeFilterFunction {

    private static final Logger log = LoggerFactory.getLogger(TraceWebClientFilter.class);

    private final InternalTokenProperties internalTokenProperties;

    public TraceWebClientFilter(InternalTokenProperties internalTokenProperties) {
        this.internalTokenProperties = internalTokenProperties;
    }

    @Override
    public Mono<ClientResponse> filter(ClientRequest request, ExchangeFunction next) {
        ClientRequest.Builder mutated = ClientRequest.from(request);

        String traceId = TraceIdContext.get();
        if (traceId != null && !request.headers().containsKey(TraceConstants.HEADER)) {
            mutated.header(TraceConstants.HEADER, traceId);
        }
        if (internalTokenProperties.isConfigured()
                && !request.headers().containsKey(TraceConstants.SERVICE_TOKEN_HEADER)) {
            mutated.header(TraceConstants.SERVICE_TOKEN_HEADER, internalTokenProperties.getToken());
        }

        return next.exchange(mutated.build())
                .doOnNext(response -> verifyReturned(request.url().toString(), traceId, response));
    }

    /** 响应侧读回比对：只 WARN，不抛异常（直连调试时下游可能没有 traceId） */
    private void verifyReturned(String url, String local, ClientResponse response) {
        if (local == null) {
            return;
        }
        String remote = response.headers().asHttpHeaders().getFirst(TraceConstants.HEADER);
        if (remote != null && !local.equals(remote)) {
            log.warn("[trace] 出站(WebClient) traceId 不一致！local={} remote={} url={}",
                    local, remote, url);
        }
    }
}