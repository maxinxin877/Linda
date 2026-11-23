package com.minicoze.server.conversation.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import com.minicoze.server.common.constant.SseEventType;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.model.AgentRuntimeContext;
import com.minicoze.server.common.model.AgentStreamEvent;
import com.minicoze.server.common.model.agent.AgentInfo;
import com.minicoze.server.common.model.agent.AgentMetaBundle;
import com.minicoze.server.conversation.dto.AgentRunRequestDTO;
import com.minicoze.server.conversation.dto.ChatRequestDTO;
import com.minicoze.server.conversation.entity.MessageEntity;
import com.minicoze.server.conversation.service.AgentConfigService;
import com.minicoze.server.conversation.service.AgentRunSummary;
import com.minicoze.server.conversation.service.AttachmentVisionService;
import com.minicoze.server.conversation.service.ChatPrepare;
import com.minicoze.server.conversation.service.ChatService;
import com.minicoze.server.conversation.service.MessageService;
import com.minicoze.server.conversation.service.PythonAgentClientService;
import com.minicoze.server.conversation.service.SseEventPublisher;
import com.minicoze.server.conversation.service.StreamCancelHandle;
import com.minicoze.server.conversation.stream.ContextCompressionService;
import com.minicoze.server.conversation.vo.MessagePageVO;

/**
 * 流式链路的「终态不悬挂」与「断开即断流」测试（2026-10-29）。
 *
 * 防的两个真实缺陷
 *
 * P1-2 终态悬挂：{@code PythonAgentClientServiceImpl#dispatch} 用
 * {@code catch (Exception)} 罩住整个 {@code onEvent.accept(event)}，
 * 本意是「推 SSE 失败不要中断整条流」。但 {@code onEvent} 里同时还干了「写终态」。
 * 一旦 {@code finish()} 抛异常被它吞掉，而 {@code claim()} 已经用掉——
 * 后续所有兜底路径的 {@code claim()} 都返回 false，再没有任何路径会写终态。
 * 结果是 {@code message} 永久 STREAMING、{@code agent_trace} 永久 RUNNING，
 * 而项目没有任何定时任务清理残留。
 *
 * P1-3 断开不断流：三个 SSE 回调原来只写终态、不调 {@code cancelByTraceId}。
 * 用户关标签页后 Reactor 订阅还活着，模型继续生成到自然结束或 305s 超时
 * ——白烧 token，还白占一个流式线程。
 *
 * 桩必须让缺陷真能发生
 *
 * 这两条都是「异常路径」，最容易写成假绿：若桩只是正常返回，
 * 生产代码里有没有 try/catch 都一样绿。所以这里的桩让
 * {@code finish()} / {@code fail()} / {@code cancelByTraceId()} 真的抛 RuntimeException。
 *
 * 反向验证方式（改完必须手动跑一遍）
 *
 * - 去掉 {@code safeFinish} 的 try/catch（改成直接 {@code chatService.finish}）→
 *    {@link #finishFailureFallsBackToFail} 必须变红；
 * - 注释掉 {@code emitter.onCompletion} 里的 {@code cancelledByClient(prep)} →
 *    {@link #completionTriggersUpstreamCancel} 与
 *    {@link #terminalIsWrittenBeforeUpstreamCancel} 必须变红。
 *
 * 注意本类用的是同步执行器（{@code Runnable::run}）：它测终态逻辑，不测并发。
 * 线程池容量由 {@code TraceExecutorConfigTest} 用真线程池覆盖，
 * 两者刻意分开——把容量塞进这条用例只会让两个失败原因糊在一起。
 */
class ChatControllerStreamTerminalTest {

    private static final Long USER_ID = 9L;
    private static final String TRACE_ID = "b".repeat(32);

    /**
     * 视觉能力的空桩。
     *
     * 本类只测终态语义，不涉及图片理解，所以两个 describeImages 都返回空串、
     * countImages 返回 0（= 本轮没有图片，控制器不会注入视觉工具）。
     * 用匿名实现而不是 lambda：该接口有三个方法，已不是函数接口。
     */
    private static AttachmentVisionService noopVision() {
        return new AttachmentVisionService() {
            @Override
            public String describeImages(Long userMessageId, Long visionConfigId,
                                         Long userId, String traceId) {
                return "";
            }

            @Override
            public String describeImages(Long userMessageId, Long visionConfigId,
                                         Long userId, String traceId,
                                         String question, Integer imageIndex) {
                return "";
            }

            @Override
            public int countImages(Long userMessageId) {
                return 0;
            }
        };
    }

    /** 两个桩共享同一份调用序列，才能断言「先终态、后断流」 */
    private final List<String> events = new ArrayList<>();

    private ChatController controller;
    private RecordingChatService chatService;
    private RecordingPythonAgentClient pythonAgentClient;
    private RecordingSsePublisher ssePublisher;

    @BeforeEach
    void setUp() {
        // chat() 第一句就是 CurrentUserHolder.requireUserId()，必须先有登录态
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(
                        String.valueOf(USER_ID), "n/a",
                        AuthorityUtils.createAuthorityList("ROLE_USER")));
        com.minicoze.server.security.TraceIdContext.bind(TRACE_ID);

        chatService = new RecordingChatService(events);
        pythonAgentClient = new RecordingPythonAgentClient(events);
        ssePublisher = new RecordingSsePublisher();
        controller = new ChatController(chatService, new StubMessageService(events),
                new StubAgentConfigService(), pythonAgentClient,
                ssePublisher,
                // 本类测的是终态语义，不涉及压缩：直接传空桩
                null, compression(),
                // 也不涉及图片理解：传空桩，describeImages 返回空串
                noopVision(),
                // 也不涉及文档解析
                (messageId, userId, traceId, budget) -> "",
                (Executor) Runnable::run);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        com.minicoze.server.security.TraceIdContext.clear();
    }

    /**
     * 一个永远不压缩的 compression 桩。
     *
     * 阈值设成 Integer.MAX_VALUE，保证 any 历史都不会触发压缩——
     * 本类测的是终态写入口径（谁先 claim、发 done 还是 error），
     * 与上下文压缩无关，压缩在这里必须是「不参与」的。
     */
    private ContextCompressionService compression() {
        return new ContextCompressionService(Integer.MAX_VALUE, 5, 1000, true);
    }

    private ChatRequestDTO req() {
        return new ChatRequestDTO(null, 1L, "你好", Map.of(), Boolean.FALSE, null);
    }

    /**
     * 手工触发 {@link SseEmitter} 的收尾回调。
     *
     * 为什么不能直接调 {@code emitter.complete()}：那个方法在没有 Servlet 容器时
     * 只是把内部 {@code complete} 标志置 true，只有当 Spring MVC 把 emitter 交给
     * {@code DeferredResult} 之后才会真正回调 {@code completionCallback}。
     * 单元测试里没有容器，{@code complete()} 是一个静默空操作——
     * 用它写断言会得到一个永远绿、也永远什么都没测的用例
     * （与「{@code Mono.just()} 同步发射」同类的坑）。
     *
     * 这里直接取出 Controller 注册进去的那个 lambda 并执行它，
     * 打的就是调用点本身：三个回调里有没有补断流，一测便知。
     */
    private static void fireCallback(SseEmitter emitter, String field) {
        try {
            // 字段在父类 ResponseBodyEmitter 上，不在 SseEmitter 上。
            //    getDeclaredField 不查父类，必须自己沿继承链往上找，
            //    否则报 NoSuchFieldException——这个错很容易被误读成「版本不兼容」。
            java.lang.reflect.Field f = null;
            for (Class<?> c = emitter.getClass(); c != null; c = c.getSuperclass()) {
                try {
                    f = c.getDeclaredField(field);
                    break;
                } catch (NoSuchFieldException ignore) {
                    // 继续往父类找
                }
            }
            assertNotNull(f, "在 " + emitter.getClass().getName() + " 的继承链上找不到 " + field);
            f.setAccessible(true);
            Object cb = f.get(emitter);
            assertNotNull(cb, "Controller 没有注册 " + field + "，这条路径的终态永远不会被写");

            // DefaultCallback 有 run()，ErrorCallback 有 accept(Throwable)，签名不同，
            // 按类型分支调，别指望统一的接口
            if (cb instanceof Runnable r) {
                r.run();
                return;
            }
            java.lang.reflect.Method m;
            try {
                m = cb.getClass().getMethod("accept", Throwable.class);
                m.setAccessible(true);
                m.invoke(cb, new java.io.IOException("client disconnected"));
                return;
            } catch (NoSuchMethodException ignore) {
                m = cb.getClass().getMethod("run");
                m.setAccessible(true);
                m.invoke(cb);
            }
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException("取 SseEmitter 回调失败：" + field, ex);
        }
    }

    private static void fireCompletion(SseEmitter emitter) {
        fireCallback(emitter, "completionCallback");
    }

    private static void fireError(SseEmitter emitter) {
        fireCallback(emitter, "errorCallback");
    }

    private static void fireTimeout(SseEmitter emitter) {
        fireCallback(emitter, "timeoutCallback");
    }

    // ---- P1-2：终态写失败必须转写失败终态 ----

    @Test
    @DisplayName("finish 抛异常 → 必须转写 FAILED（否则 message 永久 STREAMING）")
    void finishFailureFallsBackToFail() {
        // 桩让成功终态真的炸——模拟「Hikari 连接池耗尽 / 唯一键冲突」
        chatService.finishThrows = new RuntimeException("connection pool exhausted");
        pythonAgentClient.emitDone = true;

        SseEmitter emitter = controller.chat(req());

        assertNotNull(emitter);
        assertEquals(1, chatService.finishCalls, "finish 应被调用一次");
        assertTrue(chatService.failCalls >= 1,
                "finish 抛异常后没有转写失败终态：message 会永久停在 STREAMING、"
                        + "trace 永久停在 RUNNING，且没有定时任务清理。"
                        + "（根因：dispatch 的 catch(Exception) 会吞掉 onEvent 里的异常）");
        assertNotNull(chatService.lastFailMessage,
                "转写的失败原因必须有内容，否则人工修数据时无从判断");
    }

    @Test
    @DisplayName("fail 也抛异常时不能外抛（否则打断整条流的收尾）")
    void failFailureDoesNotPropagate() {
        // 两级都炸：连降级终态都写不进去（连接池彻底耗尽）
        chatService.finishThrows = new RuntimeException("boom-1");
        chatService.failThrows = new RuntimeException("boom-2");
        pythonAgentClient.emitDone = true;

        // 不能抛：抛出去会跳过 finally 里的 emitter.complete()
        SseEmitter emitter = controller.chat(req());
        assertNotNull(emitter, "safeFail 把异常外抛了，收尾被中断");
    }

    @Test
    @DisplayName("正常 done 帧：只写成功终态，不写 fail")
    void doneWritesSuccessOnly() {
        pythonAgentClient.emitDone = true;

        controller.chat(req());

        assertEquals(1, chatService.finishCalls);
        assertEquals(0, chatService.failCalls,
                "正常结束写了失败终态：会把 SUCCEEDED 覆盖成 FAILED");
    }

    // ---- N2：终态写失败降级时，绝不能把 done 发给客户端 ----

    @Test
    @DisplayName("终态降级成 FAILED → 必须发 error，绝不能发 done")
    void degradedFinishMustNotSendDone() {
        // finish 炸 → safeFinish 内部降级成 fail
        chatService.finishThrows = new RuntimeException("connection pool exhausted");
        pythonAgentClient.emitDone = true;

        controller.chat(req());

        assertFalse(ssePublisher.sent.contains(SseEventType.DONE),
                "终态已降级成 FAILED，却仍把 done 发给了客户端："
                        + "前端会当作本轮成功（不重试、不提示），而后台记的是一条 FAILED，"
                        + "两边永久不一致，用户看到的内容也和库里存的对不上。"
                        + "实际发送序列=" + ssePublisher.sent);
        assertTrue(ssePublisher.sent.contains(SseEventType.ERROR),
                "done 没发，但也没发 error：契约要求 done 与 error 只出现其一，"
                        + "两者都没有会让前端一直等下一帧直到超时。实际发送序列="
                        + ssePublisher.sent);
    }

    @Test
    @DisplayName("降级时的 error 帧必须用 50000（保存失败），不能冒充 42900 限流")
    void degradedFinishUsesInternalErrorCode() {
        chatService.finishThrows = new RuntimeException("db down");
        pythonAgentClient.emitDone = true;

        controller.chat(req());

        assertTrue(ssePublisher.errorCodes.contains(ErrorCode.INTERNAL_ERROR.getCode()),
                "降级时 error 帧的 code 不是 50000，前端会把「保存失败」误读成别的原因。"
                        + "实际 code=" + ssePublisher.errorCodes);
    }

    @Test
    @DisplayName("正常路径仍然发 done（改动不能把正常流也掐掉）")
    void normalPathStillSendsDone() {
        pythonAgentClient.emitDone = true;

        controller.chat(req());

        assertTrue(ssePublisher.sent.contains(SseEventType.DONE),
                "正常结束没发 done，前端会一直等。实际发送序列=" + ssePublisher.sent);
        assertFalse(ssePublisher.sent.contains(SseEventType.ERROR),
                "正常结束发了 error。实际发送序列=" + ssePublisher.sent);
    }

    // ---- P1-3：客户端断开必须断流 ----

    @Test
    @DisplayName("onCompletion 未写终态 → 补写终态 + 必须调 cancelByTraceId")
    void completionTriggersUpstreamCancel() {
        // 不发 done 帧：流线程正常返回但没写终态，收尾落在 finally → 回调
        SseEmitter emitter = controller.chat(req());
        fireCompletion(emitter);

        assertTrue(pythonAgentClient.cancelCalls >= 1,
                "客户端断开/关闭后没有调 cancelByTraceId：Reactor 订阅还活着，"
                        + "模型会一直生成到自然结束或 305s 超时，白烧 token 且白占流式线程");
        assertEquals(TRACE_ID, pythonAgentClient.lastCancelTraceId,
                "断流必须按本轮 traceId 精确取消，传错等于没取消");
    }

    @Test
    @DisplayName("onError（客户端断开）也必须断流")
    void errorTriggersUpstreamCancel() {
        SseEmitter emitter = controller.chat(req());
        fireError(emitter);

        assertTrue(pythonAgentClient.cancelCalls >= 1,
                "客户端连接异常时没有断流：这是最常见的断开路径（关标签页/断网/切页），"
                        + "漏了它等于 P1-3 根本没修");
    }

    @Test
    @DisplayName("onTimeout（SSE 300s 超时）也必须断流")
    void timeoutTriggersUpstreamCancel() {
        SseEmitter emitter = controller.chat(req());
        fireTimeout(emitter);

        assertTrue(pythonAgentClient.cancelCalls >= 1,
                "SSE 超时后没有断流：模型侧还会继续跑到自己的 305s 上限");
        assertTrue(events.contains("timeout"),
                "超时回调没有写 TIMEOUT 终态：" + events);
    }

    @Test
    @DisplayName("Agent 工具轮数上限会以 toolCallLimit 字段转发给 Python")
    void configuredToolCallLimitIsForwardedToPython() throws Exception {
        // 这条用例曾被一次合并冲突解决误删，于是「配置页设了轮数、实际仍走默认 3 轮」
        // 这种静默失效没有任何守卫。恢复它，并断言具体数值而不是「非空」。
        chatService.toolCallLimit = 6;
        pythonAgentClient.emitDone = true;

        controller.chat(req());

        assertNotNull(pythonAgentClient.lastRequest);
        String requestJson = new ObjectMapper().writeValueAsString(pythonAgentClient.lastRequest);
        assertEquals(6, new ObjectMapper().readTree(requestJson).path("toolCallLimit").asInt(),
                "轮数上限没送到 Python：模型会一直在默认 3 轮收尾");
    }

    @Test
    @DisplayName("三个回调都要断流（缺一个就有一条路径漏）")
    void allThreeCallbacksCancel() {
        // 分别用三个全新实例，避免「第一个 claim 成功后其余直接空转」掩盖缺失
        for (String which : new String[] {"completion", "error", "timeout"}) {
            RecordingPythonAgentClient client = new RecordingPythonAgentClient(new ArrayList<>());
            ChatController c = new ChatController(new RecordingChatService(new ArrayList<>()),
                    new StubMessageService(new ArrayList<>()), new StubAgentConfigService(), client,
                    new RecordingSsePublisher(), null, compression(),
                    noopVision(),
                    (messageId, userId, traceId, budget) -> "",
                    (Executor) Runnable::run);

            SseEmitter emitter = c.chat(req());
            switch (which) {
                case "completion" -> fireCompletion(emitter);
                case "error" -> fireError(emitter);
                default -> fireTimeout(emitter);
            }

            assertTrue(client.cancelCalls >= 1, which + " 回调里没有断流");
        }
    }

    @Test
    @DisplayName("先写终态、再断流（顺序反了会把「用户停止」记成 FAILED）")
    void terminalIsWrittenBeforeUpstreamCancel() {
        SseEmitter emitter = controller.chat(req());
        // 流线程未写终态 → onCompletion 取到抢占权 → 补写 fail → 再断流
        fireCompletion(emitter);

        int terminalAt = events.indexOf("fail");
        int finishAt = events.indexOf("finish");
        int terminal = Math.max(terminalAt, finishAt);
        int cancelAt = events.indexOf("cancel");

        assertTrue(terminal >= 0, "没有任何终态写入：" + events);
        assertTrue(cancelAt >= 0, "没有断流调用：" + events);
        assertTrue(terminal < cancelAt,
                "顺序反了：先断流再写终态，流线程会先收到取消异常、先写 FAILED，"
                        + "于是「用户主动停止」被记成故障。实际顺序=" + events);
    }

    @Test
    @DisplayName("断流本身抛异常不能影响已写的终态（也不能中断收尾）")
    void cancelFailureDoesNotBreakTeardown() {
        pythonAgentClient.cancelThrows = new RuntimeException("reactor disposed");
        SseEmitter emitter = controller.chat(req());

        // 不能抛：抛出去 onCompletion 就中断了
        fireCompletion(emitter);
        assertTrue(pythonAgentClient.cancelCalls >= 1);
        assertTrue(events.contains("fail"), "终态应在断流之前就写好：" + events);
    }

    // ---- P3-1：取消路径要 claim，别把 ABORTED 覆盖成 FAILED ----

    @Test
    @DisplayName("已被用户中断的流不得再写 fail（否则 ABORTED 被覆盖成 FAILED）")
    void cancelledStreamDoesNotWriteFail() {
        // run() 正常返回，但句柄已处于已取消状态——这是真实路径：
        // abort 从另一个线程 dispose 掉订阅后，blockLast() 直接返回而不是抛异常
        pythonAgentClient.returnCancelledHandle = true;

        controller.chat(req());

        assertEquals(0, chatService.failCalls,
                "被用户中断的流写了 fail：abort() 已落 ABORTED，这里覆盖成 FAILED，"
                        + "用户明明是自己停的，链路却记成故障");
    }

    @Test
    @DisplayName("中断后已生成的部分内容要落库（用户点停止再刷新不该丢回答）")
    void cancelledStreamPersistsPartial() {
        pythonAgentClient.returnCancelledHandle = true;

        controller.chat(req());

        assertTrue(events.contains("abortPartial"),
                "中断后没有调用 abortAssistantByTraceId(partialText)："
                        + "用户已看到的那半段回答刷新后就消失了。实际调用=" + events);
    }

    // ---- 桩 ----

    /** 记录调用顺序与参数的 ChatService 桩 */
    private static final class RecordingChatService implements ChatService {

        final List<String> events;
        int finishCalls;
        int failCalls;
        String lastFailMessage;
        RuntimeException finishThrows;
        RuntimeException failThrows;
        /** 非 null 时 prepare 会把 AgentInfo 带上这个轮数上限（用于验证透传） */
        Integer toolCallLimit;

        RecordingChatService(List<String> events) {
            this.events = events;
        }

        @Override
        public ChatPrepare prepare(ChatRequestDTO req, String traceId, Long userId) {
            events.add("prepare");
            // agentInfo 只有配了轮数上限时才构造（本类不需要其它字段）
            AgentInfo info = toolCallLimit == null ? null : new AgentInfo(
                    1L, null, null, null, null, null, null, null, null,
                    List.of(), List.of(), List.of(), toolCallLimit,
                    // 本类不测视觉：visionConfigId 传 null
                    null, userId);
            return new ChatPrepare(1L, 2L, userId, 11L, 12L, 2, traceId, false,
                    req.content(), "你好", info, 0);
        }

        @Override
        public void finish(ChatPrepare prep, String aggregatedText, AgentRunSummary summary) {
            // 两参数版本保留：Controller 现在走带压缩耗时的那条，
            // 但接口里两个重载都在，桩必须都实现
            events.add("finish");
            finishCalls++;
            if (finishThrows != null) {
                throw finishThrows;
            }
        }

        @Override
        public void finish(ChatPrepare prep, String aggregatedText, AgentRunSummary summary,
                           Integer compressCostMs) {
            // 与上游接口的带压缩耗时重载对齐；本测试类不关心该值，
            // 但要保证 Controller 走的是这条路径而不是老重载
            finish(prep, aggregatedText, summary);
        }

        @Override
        public void fail(ChatPrepare prep, String partialText, Integer code, String errorMessage) {
            events.add("fail");
            failCalls++;
            lastFailMessage = errorMessage;
            if (failThrows != null) {
                throw failThrows;
            }
        }

        @Override
        public void timeout(ChatPrepare prep, String partialText) {
            events.add("timeout");
        }

        @Override
        public boolean abort(String traceId, Long conversationId, Long userId) {
            events.add("abort");
            return true;
        }
    }

    /** 记录断流调用的 PythonAgentClient 桩 */
    private static final class RecordingPythonAgentClient implements PythonAgentClientService {

        final List<String> events;
        int cancelCalls;
        String lastCancelTraceId;
        RuntimeException cancelThrows;
        boolean emitDone;
        boolean returnCancelledHandle;
        /** 最近一次发给 Python 的请求体，用于断言字段透传 */
        AgentRunRequestDTO lastRequest;

        RecordingPythonAgentClient(List<String> events) {
            this.events = events;
        }

        @Override
        public StreamCancelHandle run(AgentRunRequestDTO request,
                java.util.function.Consumer<AgentStreamEvent> onEvent) {
            lastRequest = request;
            if (emitDone) {
                // 真推一帧 done → 走到 switch 的 DONE 分支 → 那里调 safeFinish
                onEvent.accept(new AgentStreamEvent(SseEventType.DONE, Map.of("message", "ok")));
            }
            if (returnCancelledHandle) {
                // 必须先推一个 token：persistPartialOnAbort 在 buffer 为空时
                //    直接 return（空内容没东西可落，这是对的）。
                //    桩不推 token 就永远走不到「落部分内容」那段代码，
                //    用例会绿得毫无意义。
                onEvent.accept(new AgentStreamEvent(SseEventType.TOKEN,
                        Map.of("text", "已经生成的一半")));
                return new CancelledHandle();
            }
            return StreamCancelHandle.NONE;
        }

        @Override
        public boolean cancelByTraceId(String traceId) {
            events.add("cancel");
            cancelCalls++;
            lastCancelTraceId = traceId;
            if (cancelThrows != null) {
                throw cancelThrows;
            }
            return true;
        }
    }

    /** 已取消的句柄：让 streamTo 走「用户主动停止」分支 */
    private static final class CancelledHandle implements StreamCancelHandle {
        @Override
        public void cancel() {
            // 已取消，幂等
        }

        @Override
        public boolean isCancelled() {
            return true;
        }
    }

    /** SseEventPublisher 桩：只记调用，不真写响应 */
    /** SSE 帧录制桩：N2 要断言「终态失败时绝不能再发 done」 */
    private final class RecordingSsePublisher implements SseEventPublisher {

        /** 按发送顺序记录事件名，如 ["start", "token", "done"] */
        final List<String> sent = new ArrayList<>();
        /** 记录 error 帧的 code，用于区分「42900 拒绝」与「50000 保存失败」 */
        final List<Integer> errorCodes = new ArrayList<>();

        @Override
        public void sendStart(SseEmitter emitter, Long conversationId, Long userMessageId,
                Long assistantMessageId, int assistantSeq, String traceId) {
            sent.add(SseEventType.START);
        }

        @Override
        public void sendToken(SseEmitter emitter, String text, boolean reasoning) {
            sent.add(SseEventType.TOKEN);
        }

        @Override
        public void sendToolCall(SseEmitter emitter, Map<String, Object> data) {
            sent.add(SseEventType.TOOL_CALL);
        }

        @Override
        public void sendToolResult(SseEmitter emitter, Map<String, Object> data) {
            sent.add(SseEventType.TOOL_RESULT);
        }

        @Override
        public void sendReference(SseEmitter emitter, Map<String, Object> data) {
            sent.add(SseEventType.REFERENCE);
        }

        @Override
        public void sendDone(SseEmitter emitter, Map<String, Object> data) {
            sent.add(SseEventType.DONE);
        }

        @Override
        public void sendError(SseEmitter emitter, int code, String message) {
            sent.add(SseEventType.ERROR);
            errorCodes.add(code);
        }
    }

    /** MessageService 桩：本类只测终态与断流，不碰消息查询 */
    private static final class StubMessageService implements MessageService {

        private final List<String> events;

        StubMessageService(List<String> events) {
            this.events = events;
        }

        @Override
        public void insert(MessageEntity message) {
        }

        @Override
        public boolean completeAssistant(Long messageId, String content, String model,
                String tokenUsageJson, String status, Integer latencyMs, Integer ttftMs,
                String errorMessage) {
            return true;
        }

        @Override
        public boolean failAssistant(Long messageId, String errorMessage) {
            return true;
        }

        @Override
        public int abortAssistantByTraceId(String traceId) {
            return 1;
        }

        @Override
        public int abortAssistantByTraceId(String traceId, String partialText) {
            // 记一笔：中断路径落部分内容靠这个方法，它就是「用户点停止后
            //    刷新还能看到半段回答」的唯一实现点
            events.add("abortPartial");
            return 1;
        }

        @Override
        public MessagePageVO pageByConversation(Long conversationId, Integer cursor, int limit) {
            return null;
        }

        @Override
        public List<MessageEntity> listRecentByConversation(Long conversationId, int limit) {
            return List.of();
        }

        @Override
        public List<MessageEntity> listByTraceId(String traceId) {
            return List.of();
        }
    }

    /** AgentConfigService 桩：返回空壳配置，让流线程能走通 buildContext */
    private static final class StubAgentConfigService implements AgentConfigService {

        @Override
        public AgentRuntimeContext.AgentConfig build(AgentInfo info, AgentMetaBundle bundle,
                Long agentId) {
            return buildForTrace(info, agentId);
        }

        @Override
        public AgentRuntimeContext.AgentConfig buildForTrace(AgentInfo info, Long agentId) {
            return new AgentRuntimeContext.AgentConfig(
                    agentId, 1L, null, null, null, null, "", 0.7, null, 4096, null, Map.of(), null);
        }

        @Override
        public int historyTurns(AgentInfo info) {
            return 0;
        }

        @Override
        public AgentRuntimeContext buildContext(AgentInfo info,
                List<AgentRuntimeContext.AgentMessage> history, String content,
                Map<String, Object> variables, Long conversationId, Long userMessageId,
                Long agentId) {
            // 7 个字段，别漏 tools / traceId：前者 null 表示不出工具，
            // 后者传 null 因为 traceId 走 HTTP 头（契约里明确不进报文体）
            return new AgentRuntimeContext(buildForTrace(info, agentId), history,
                    List.of(), variables, conversationId, null, userMessageId);
        }
    }
}
