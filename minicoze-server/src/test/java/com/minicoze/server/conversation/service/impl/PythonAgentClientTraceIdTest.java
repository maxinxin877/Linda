package com.minicoze.server.conversation.service.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.conversation.dto.AgentRunRequestDTO;
import com.minicoze.server.security.TraceIdContext;

import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * {@link PythonAgentClientServiceImpl} 的 traceId 跨线程传递回归测试。
 *
 * <p>🔴 <b>这个类是为一个真实缺陷写的</b>：原实现用
 * {@code webClient...subscribe(onNext, onError, onComplete)} 消费 NDJSON 流，
 * <b>没指定 Scheduler</b>，三个回调全都跑在 Reactor 的 IO 线程
 * （{@code reactor-http-nio-*}）上。MDC 与 {@link TraceIdContext} 都是 ThreadLocal，
 * 不会自动跨线程；{@code TraceMdcTaskDecorator} 只装饰 {@code traceExecutor} 提交的任务，
 * 覆盖不到 Reactor 的事件循环线程。<b>症状</b>：流式期间所有日志打成 {@code [traceId=-]}。
 *
 * <p>🔴 <b>桩必须让回调真的跑在别的线程上，否则测不出任何问题</b>。
 * 这是一个实际踩过的坑：最初用
 * <pre>{@code .exchangeFunction(r -> Mono.just(ClientResponse.create(...).body(...).build()))}</pre>
 * 结果回调在<b>调用线程</b>上同步执行（{@code Mono.just} 是同步发射的），
 * 于是「去掉修复代码」测试依然全绿——假覆盖。
 * 改为 {@code Mono.fromCallable(...).subscribeOn(Schedulers.boundedElastic())} 后，
 * 回调落到 {@code boundedElastic-N}，才真正复现缺陷。
 *
 * <p>本类的 {@link #callbacksRunOffCallerThread()} 是那条护栏：它断言回调线程
 * <b>不等于</b>调用线程。少了这一条，其余用例随时可能退化成假覆盖。
 */
@DisplayName("PythonAgentClient：traceId 跨 Reactor 线程传递")
class PythonAgentClientTraceIdTest {

    private static final String TRACE_ID = "c".repeat(32);

    @AfterEach
    void tearDown() {
        TraceIdContext.clear();
        MDC.clear();
    }

    /**
     * 造一个回调真的跑在别的线程上的 WebClient。
     *
     * <p>{@code Mono.fromCallable(...).subscribeOn(boundedElastic)} 是复现缺陷的关键——
     * 换成 {@code Mono.just(...)} 会让回调同步跑在调用线程，测试将失去意义。
     */
    private WebClient asyncClientReturning(String... ndjsonLines) {
        String body = String.join("\n", ndjsonLines);
        return WebClient.builder()
                .exchangeFunction(request -> Mono
                        .fromCallable(() -> ClientResponse.create(HttpStatus.OK)
                                .header("Content-Type", MediaType.APPLICATION_NDJSON_VALUE)
                                .body(body)
                                .build())
                        .subscribeOn(Schedulers.boundedElastic()))
                .build();
    }

    private PythonAgentClientServiceImpl client(WebClient webClient) {
        return new PythonAgentClientServiceImpl(webClient, new ObjectMapper(), 50_000);
    }

    @Test
    @DisplayName("🔴 护栏：回调必须跑在非调用线程上（否则本类其余用例都是假覆盖）")
    void callbacksRunOffCallerThread() {
        TraceIdContext.bind(TRACE_ID);

        List<String> threads = new CopyOnWriteArrayList<>();
        client(asyncClientReturning(
                "{\"type\":\"token\",\"data\":{\"text\":\"a\"}}",
                "{\"type\":\"done\",\"data\":{}}"))
                .run(new AgentRunRequestDTO(null, 30, null),
                        event -> threads.add(Thread.currentThread().getName()));

        assertEquals(2, threads.size());
        for (String name : threads) {
            assertNotEquals(Thread.currentThread().getName(), name,
                    "桩没有把回调推到别的线程，本类的断言将失去意义");
        }
    }

    @Test
    @DisplayName("🔴 回调线程上必须能读到 traceId（否则 logback 打出 [traceId=-]）")
    void traceIdVisibleInsideCallback() {
        TraceIdContext.bind(TRACE_ID);

        List<String> threadLocalSeen = Collections.synchronizedList(new java.util.ArrayList<>());
        List<String> mdcSeen = Collections.synchronizedList(new java.util.ArrayList<>());

        client(asyncClientReturning(
                "{\"type\":\"token\",\"data\":{\"text\":\"你\"}}",
                "{\"type\":\"token\",\"data\":{\"text\":\"好\"}}",
                "{\"type\":\"done\",\"data\":{}}"))
                .run(new AgentRunRequestDTO(null, 30, null), event -> {
                    // 回调发生在 Reactor 线程上，这里读到的就是 logback 会看到的值
                    threadLocalSeen.add(String.valueOf(TraceIdContext.get()));
                    mdcSeen.add(String.valueOf(MDC.get("traceId")));
                });

        assertEquals(3, threadLocalSeen.size(), "三条 NDJSON 应各触发一次回调");
        for (String seen : threadLocalSeen) {
            assertEquals(TRACE_ID, seen, "ThreadLocal 必须已绑定，否则业务代码读不到 traceId");
        }
        for (String seen : mdcSeen) {
            assertEquals(TRACE_ID, seen, "MDC 必须已绑定，否则 logback 前缀为空");
        }
    }

    @Test
    @DisplayName("🔴 调用线程的 traceId 不能被 withTrace 的清理误删")
    void callerThreadContextPreserved() {
        TraceIdContext.bind(TRACE_ID);

        client(asyncClientReturning("{\"type\":\"done\",\"data\":{}}"))
                .run(new AgentRunRequestDTO(null, 30, null), event -> { });

        assertEquals(TRACE_ID, TraceIdContext.get(),
                "withTrace 必须还原「执行前快照」，不能把调用方线程的 context 一并清掉");
        assertEquals(TRACE_ID, MDC.get("traceId"), "MDC 同理");
    }

    @Test
    @DisplayName("非请求线程调用（traceId 为 null）不应抛异常，也不应凭空塞一个值")
    void nullTraceIdDoesNotThrow() {
        TraceIdContext.clear();

        List<String> seen = new CopyOnWriteArrayList<>();
        client(asyncClientReturning("{\"type\":\"done\",\"data\":{}}"))
                .run(new AgentRunRequestDTO(null, 30, null), event -> seen.add("ok"));

        assertEquals(1, seen.size());
        assertNull(TraceIdContext.get(), "调用线程本就没有 traceId，不应被凭空塞一个");
    }

    @Test
    @DisplayName("错误路径也要能定位：5xx 会翻译成 50201，且调用线程 traceId 仍在")
    void errorPathKeepsTraceId() {
        TraceIdContext.bind(TRACE_ID);

        WebClient failing = WebClient.builder()
                .exchangeFunction(request -> Mono
                        .fromCallable(() -> ClientResponse.create(HttpStatus.INTERNAL_SERVER_ERROR)
                                .header("Content-Type", MediaType.APPLICATION_NDJSON_VALUE)
                                .body("boom")
                                .build())
                        .subscribeOn(Schedulers.boundedElastic()))
                .build();

        BusinessException ex = assertThrows(BusinessException.class,
                () -> client(failing).run(new AgentRunRequestDTO(null, 30, null), event -> { }));

        assertEquals(ErrorCode.UPSTREAM_ERROR.getCode(), ex.getCode());
        assertEquals(TRACE_ID, TraceIdContext.get(),
                "translate() 的 error 日志跑在调用线程，必须仍有 traceId");
    }

    @Test
    @DisplayName("帧数超限中断时，抛出的是 STREAM_TOO_LONG 而非被吞掉")
    void streamTooLongStillPropagates() {
        TraceIdContext.bind(TRACE_ID);

        PythonAgentClientServiceImpl c = new PythonAgentClientServiceImpl(
                asyncClientReturning(
                        "{\"type\":\"token\",\"data\":{\"text\":\"1\"}}",
                        "{\"type\":\"token\",\"data\":{\"text\":\"2\"}}",
                        "{\"type\":\"token\",\"data\":{\"text\":\"3\"}}"),
                new ObjectMapper(), 2);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> c.run(new AgentRunRequestDTO(null, 30, null), event -> { }));

        assertEquals(ErrorCode.STREAM_TOO_LONG.getCode(), ex.getCode());
        assertTrue(true);
    }

    /**
     * 兜底：即使 latch 已经 countDown，callback 里异常也不能让 run() 静默返回成功。
     * （onError 路径把异常放进 failure，由 translate 翻译后上抛）
     */
    @Test
    @DisplayName("onError 不能被吞：异常必须冒泡成业务码")
    void onErrorIsNotSwallowed() throws Exception {
        TraceIdContext.bind(TRACE_ID);

        CountDownLatch fired = new CountDownLatch(1);
        WebClient failing = WebClient.builder()
                .exchangeFunction(request -> Mono
                        .<ClientResponse>error(new IllegalStateException("boom"))
                        .subscribeOn(Schedulers.boundedElastic()))
                .build();

        BusinessException ex = assertThrows(BusinessException.class,
                () -> client(failing).run(new AgentRunRequestDTO(null, 30, null), event -> { }));

        // 🔴 未分类异常必须是 50201，不能是 50401。曾经 translate 的兜底分支
        //    把所有未知异常都判成「超时」，症状是把排查方向指向「下游慢」，与真因无关。
        assertEquals(ErrorCode.UPSTREAM_ERROR.getCode(), ex.getCode(),
                "未分类异常不能被误判成超时（50401），会指错排查方向");
        fired.countDown();
        assertTrue(fired.await(1, TimeUnit.SECONDS));
    }

    /**
     * 与 {@link #onErrorIsNotSwallowed()} 成对：真正超时仍须是 50401。
     *
     * <p>没有这一条，把兜底分支整个删掉也能让上面那条通过——那就成了另一种假覆盖。
     */
    @Test
    @DisplayName("🔴 真正的超时仍必须是 50401（收窄兜底不能把真超时一起改掉）")
    void realTimeoutMapsToGatewayTimeout() {
        TraceIdContext.bind(TRACE_ID);

        WebClient hanging = WebClient.builder()
                .exchangeFunction(request -> Mono
                        .<ClientResponse>error(new java.util.concurrent.TimeoutException())
                        .subscribeOn(Schedulers.boundedElastic()))
                .build();

        BusinessException ex = assertThrows(BusinessException.class,
                () -> client(hanging).run(new AgentRunRequestDTO(null, 30, null), event -> { }));

        assertEquals(ErrorCode.AGENT_TIMEOUT.getCode(), ex.getCode());
    }
}