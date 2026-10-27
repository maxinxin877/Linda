package com.minicoze.server.conversation.service.impl;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientRequestException;
import org.springframework.web.reactive.function.client.WebClientResponseException;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.common.model.AgentStreamEvent;
import com.minicoze.server.config.HttpClientConfig;
import com.minicoze.server.conversation.dto.AgentRunRequestDTO;
import com.minicoze.server.conversation.service.PythonAgentClientService;
import com.minicoze.server.conversation.service.StreamCancelHandle;
import com.minicoze.server.security.TraceIdContext;

import reactor.core.Disposable;

/** {@link PythonAgentClientService} 实现。 */
@Service
public class PythonAgentClientServiceImpl implements PythonAgentClientService {

    private static final Logger log = LoggerFactory.getLogger(PythonAgentClientServiceImpl.class);

    /**
     * 单条流的帧数上限，超限按 {@link ErrorCode#STREAM_TOO_LONG} 断流。
     *
     * <p>默认 5 万帧且可配置：一帧≈一个 token，推理模型的思维链同样占 {@code max_tokens}，
     * 多轮工具调用又会重置预算——阈值定小会误伤正常长任务。它拦的是「模型死循环吐 token」
     * 这类失控，那种情况帧数会到几十万级。
     */
    private static final int DEFAULT_MAX_STREAM_EVENTS = 50_000;

    /** 等待兜底余量：正常由 reactor 的 timeout 唤醒，这里只防 latch 永远等不到 */
    private static final long AWAIT_GRACE_MILLIS = 5_000L;

    /**
     * traceId → 取消句柄。
     *
     * <p>🔴 放在实现类而不是调用方：{@code run()} 阻塞期间句柄还没返回，
     * 而「用户点停止」恰恰是这段时间从另一线程进来的。有此表 stop 线程才能定位到流。
     */
    private final Map<String, StreamCancelHandle> inflight = new ConcurrentHashMap<>();

    private final WebClient webClient;
    private final ObjectMapper objectMapper;
    private final int maxStreamEvents;

    public PythonAgentClientServiceImpl(WebClient aiWebClient, ObjectMapper objectMapper,
                                        @Value("${minicoze.stream.max-events:50000}") int maxStreamEvents) {
        this.webClient = aiWebClient;
        this.objectMapper = objectMapper;
        this.maxStreamEvents = maxStreamEvents > 0 ? maxStreamEvents : DEFAULT_MAX_STREAM_EVENTS;
    }

    @Override
    public StreamCancelHandle run(AgentRunRequestDTO request, Consumer<AgentStreamEvent> onEvent) {
        Duration timeout = Duration.ofSeconds(request.timeoutSecondsOrDefault());
        String traceId = TraceIdContext.get();

        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        AtomicBoolean cancelled = new AtomicBoolean(false);
        AtomicInteger frames = new AtomicInteger();

        // 🔴 用 subscribe + latch 而非 blockLast：后者返回 void，拿不到 Disposable
        //    就无法从别的线程打断——这是「中断不断流」的技术根因。
        //    NDJSON（一行一个 JSON），不是 SSE，混淆会导致解析全失败。
        //
        // 🔴 traceId 必须手动搬过线程：不指定 Scheduler 时三个回调都跑在
        //    reactor-http-nio-* 上，那里没有 MDC 也没有 ThreadLocal，
        //    TraceMdcTaskDecorator 只装饰 traceExecutor 提交的任务，覆盖不到。
        //    不搬的后果是流式期间全部日志打成 [traceId=-]——流式链路恰恰最需要 traceId。
        Disposable disposable = webClient.post()
                .uri(HttpClientConfig.AI_AGENT_RUN_PATH)
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_NDJSON)
                .bodyValue(request)
                .retrieve()
                .bodyToFlux(String.class)
                .timeout(timeout)
                .subscribe(
                        line -> withTrace(traceId, () -> {
                            // 🔴 取消后必须立刻停止派发：dispose() 只断开订阅，
                            //    已进入 reactor 缓冲的帧仍会继续回调，用户点了停止还会再冒出 token
                            if (cancelled.get()) {
                                return;
                            }
                            // 超限抛异常 → Reactor 转成 onError 并取消上游，连接随之断开
                            if (frames.incrementAndGet() > maxStreamEvents) {
                                throw new BusinessException(ErrorCode.STREAM_TOO_LONG);
                            }
                            dispatch(line, onEvent);
                        }),
                        ex -> withTrace(traceId, () -> {
                            failure.set(ex);
                            done.countDown();
                        }),
                        () -> withTrace(traceId, done::countDown));

        StreamCancelHandle handle = new DisposableHandle(disposable, done, cancelled);
        register(traceId, handle);

        try {
            long awaitMillis = timeout.toMillis() + AWAIT_GRACE_MILLIS;
            if (!done.await(awaitMillis, TimeUnit.MILLISECONDS)) {
                disposable.dispose();
                throw new BusinessException(ErrorCode.AGENT_TIMEOUT);
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            disposable.dispose();
            throw new BusinessException(ErrorCode.UPSTREAM_ERROR, "流等待被中断");
        } finally {
            unregister(traceId, handle);
        }

        // 🔴 取消要单独判：abort 已把 trace/message 写成 ABORTED，
        //    这里若按异常处理会再写一次 FAILED，把「用户主动停止」记成故障
        if (cancelled.get()) {
            log.info("[chat] Python 流已被中断 traceId={} frames={}", traceId, frames.get());
            return handle;
        }

        Throwable ex = failure.get();
        if (ex == null) {
            log.info("[chat] Python 流式正常结束 traceId={} frames={}", traceId, frames.get());
            return handle;
        }
        throw translate(ex, request.timeoutSecondsOrDefault());
    }

    @Override
    public boolean cancelByTraceId(String traceId) {
        if (traceId == null || traceId.isBlank()) {
            return false;
        }
        StreamCancelHandle handle = inflight.get(traceId);
        if (handle == null) {
            return false;
        }
        handle.cancel();
        return true;
    }

    private void register(String traceId, StreamCancelHandle handle) {
        if (traceId != null && !traceId.isBlank()) {
            inflight.put(traceId, handle);
        }
    }

    private void unregister(String traceId, StreamCancelHandle handle) {
        if (traceId != null && !traceId.isBlank()) {
            // 带值移除：避免误删同 traceId 的后一条流（重试场景）
            inflight.remove(traceId, handle);
        }
    }

    /**
     * 在回调线程上临时绑定 traceId，执行完毕立即还原。
     *
     * <p>🔴 <b>为什么需要它</b>：{@code webClient...subscribe(...)} 未指定 Scheduler 时，
     * 三个回调都跑在 {@code reactor-http-nio-*} 线程上。MDC 与
     * {@link TraceIdContext} 都是 ThreadLocal，不会自动跨线程；而
     * {@code TraceMdcTaskDecorator} 只装饰 {@code traceExecutor} 提交的任务，
     * 覆盖不到 Reactor 的事件循环线程。结果就是流式期间所有日志打成 {@code [traceId=-]}。
     *
     * <p>🔴 <b>必须用 try/finally 还原快照，而不是简单 clear</b>：Reactor 线程是复用的，
     * 直接 {@code clear()} 会连带清掉该线程上可能存在的其他上下文；忘记清理则会把本请求的
     * traceId 泄漏给复用该线程的下一个不相干请求。保存「执行前快照」并在 finally 还原，
     * 两种风险都规避。
     *
     * <p>不用 {@code Hooks.onEachOperator} 或 {@code contextWrite}：前者影响全局所有流、
     * 埋雷太深；后者只能传 Reactor Context，读不到 {@link TraceIdContext} 这个 ThreadLocal。
     *
     * @param traceId 提交线程上捕获的 traceId；为 null 时只执行不绑定（非请求线程的正常情形）
     */
    private void withTrace(String traceId, Runnable action) {
        String previousTraceId = TraceIdContext.get();
        Map<String, String> previousMdc = MDC.getCopyOfContextMap();
        try {
            if (traceId != null) {
                TraceIdContext.bind(traceId);
            }
            action.run();
        } finally {
            if (previousMdc != null) {
                MDC.setContextMap(previousMdc);
            } else {
                MDC.clear();
            }
            if (previousTraceId != null) {
                TraceIdContext.bind(previousTraceId);
            } else {
                TraceIdContext.clear();
            }
        }
    }

    /** 把 Reactor 异常翻译成业务码。取消不在此列，已在上层短路 */
    private RuntimeException translate(Throwable ex, int timeoutSeconds) {
        if (ex instanceof BusinessException be) {
            // 帧数超限是主动抛的业务异常，原样上抛
            return be;
        }
        if (ex instanceof WebClientResponseException wre) {
            // Python 返回了非 2xx：4xx 多半是内部令牌不对，5xx 是它自己崩了
            log.error("[chat] Python 返回异常 status={} traceId={}",
                    wre.getStatusCode(), TraceIdContext.get());
            return new BusinessException(ErrorCode.UPSTREAM_ERROR,
                    "Agent 服务返回异常（HTTP " + wre.getStatusCode().value() + "）");
        }
        if (ex instanceof WebClientRequestException) {
            log.error("[chat] Python 不可达 traceId={}", TraceIdContext.get(), ex);
            return new BusinessException(ErrorCode.UPSTREAM_ERROR, "Agent 服务不可达");
        }
        if (ex instanceof TimeoutException) {
            log.error("[chat] Python 流式超时（上限 {}s）traceId={}", timeoutSeconds, TraceIdContext.get(), ex);
            return new BusinessException(ErrorCode.AGENT_TIMEOUT);
        }
        // 🔴 兜底不再当作超时：50401 会把人引去查「下游慢」，而走到这里的异常与超时无关。
        //    宁可给一个模糊的 50201，也不要给一个明确但错误的诊断方向。
        log.error("[chat] Python 流式异常（未分类）traceId={}", TraceIdContext.get(), ex);
        return new BusinessException(ErrorCode.UPSTREAM_ERROR,
                "Agent 服务流式异常：" + ex.getClass().getSimpleName());
    }

    /** 解析一行并回调。解析失败或回调抛异常都不中断流 */
    private void dispatch(String line, Consumer<AgentStreamEvent> onEvent) {
        JsonNode node = parse(line);
        if (node == null) {
            return;
        }
        String type = node.path("type").asText(null);
        if (type == null || type.isBlank()) {
            return;
        }
        AgentStreamEvent event = new AgentStreamEvent(type,
                objectMapper.convertValue(node.path("data"), java.util.Map.class));
        try {
            onEvent.accept(event);
        } catch (Exception ex) {
            // 🔴 推 SSE 失败不能中断流——用户已看到的内容会突然断掉
            log.warn("[chat] SSE 帧推送失败 traceId={} type={}", TraceIdContext.get(), type, ex);
        }
    }

    private JsonNode parse(String line) {
        if (line == null || line.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readTree(line);
        } catch (Exception ex) {
            // 可能是心跳行或脏数据，跳过即可
            log.warn("[chat] NDJSON 行解析失败已跳过 traceId={} line={}",
                    TraceIdContext.get(), abbreviate(line));
            return null;
        }
    }

    private String abbreviate(String s) {
        return s.length() <= 200 ? s : s.substring(0, 200) + "...";
    }

    /** 取消句柄实现：dispose 上游并唤醒等待线程 */
    private static final class DisposableHandle implements StreamCancelHandle {

        private final Disposable disposable;
        private final CountDownLatch done;
        private final AtomicBoolean cancelled;

        private DisposableHandle(Disposable disposable, CountDownLatch done, AtomicBoolean cancelled) {
            this.disposable = disposable;
            this.done = done;
            this.cancelled = cancelled;
        }

        @Override
        public void cancel() {
            // 🔴 必须 countDown：Reactor 取消时通常不回调 onComplete，只靠 latch 会永久阻塞
            if (cancelled.compareAndSet(false, true)) {
                disposable.dispose();
                done.countDown();
            }
        }

        @Override
        public boolean isCancelled() {
            return cancelled.get();
        }
    }
}