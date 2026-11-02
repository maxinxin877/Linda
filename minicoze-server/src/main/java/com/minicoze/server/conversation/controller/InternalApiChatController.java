package com.minicoze.server.conversation.controller;

import java.util.Map;
import java.util.concurrent.Executor;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.constant.SseEventType;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.common.exception.AgentRuntimeContext;
import com.minicoze.server.config.TraceExecutorConfig;
import com.minicoze.server.conversation.dto.AgentRunRequestDTO;
import com.minicoze.server.conversation.dto.ApiChatRequestDTO;
import com.minicoze.server.conversation.service.AgentConfigService;
import com.minicoze.server.conversation.service.AgentRunSummary;
import com.minicoze.server.conversation.service.ApiChatPrepare;
import com.minicoze.server.conversation.service.ApiChatService;
import com.minicoze.server.conversation.service.PythonAgentClientService;
import com.minicoze.server.conversation.service.SseEventPublisher;
import com.minicoze.server.conversation.service.StreamCancelHandle;
import com.minicoze.server.security.TraceIdContext;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

/**
 * 外部 API / SDK 对话入口（核心 D 调用）。
 *
 * 路径 {@code /internal/} 命中 {@code InternalAuthFilter}（校验 {@code X-Service-Token}），
 * 并由 {@code JwtAuthenticationFilter.authenticateInternal()} 授予
 * {@code ROLE_INTERNAL_SERVICE}。不走 JWT：调用方是同一进程内的核心 D，扩散
 * {@code JWT_SECRET} 等于谁能伪造任意用户；服务间令牌把爆炸半径锁在内部接口。
 *
 * context-path 是 /api，对外实际是 {@code POST /api/internal/agent/sdk-stream}。
 *
 * 与 {@link ChatController} 的差别：user_id 取自 {@code X-User-Id}（D 从 api_key 反查）；
 * 不落 conversation / message；没有停止接口，调用方靠断开连接停止
 * ——<b>断开连接现在真的会停止</b>（三个 SSE 回调里补了断流，见 {@link #cancelledByCaller}）。
 */
@Tag(name = "对话-外部 SDK 入口",
        description = "供核心 D（API Key 体系）进程内调用的对话入口。鉴权走 X-Service-Token，不走 JWT")
@RestController
@RequestMapping("/internal/agent")
public class InternalApiChatController {

    private static final Logger log = LoggerFactory.getLogger(InternalApiChatController.class);

    /** SseEmitter 超时，与 Python 侧 timeoutSeconds（300s）对齐 */
    private static final long SSE_TIMEOUT_MS = 300_000L;

    /**
     * 调用方用户 id 请求头。
     *
     * 由核心 D 从 {@code api_key.user_id} 反查后填入，不能做成请求体字段：
     * 请求体由外部调用方控制，信它等于谁都能冒充他人消耗 token、写 agent_trace。
     */
    private static final String USER_ID_HEADER = "X-User-Id";

    private final ApiChatService apiChatService;
    private final AgentConfigService agentConfigService;
    private final PythonAgentClientService pythonAgentClient;
    private final SseEventPublisher ssePublisher;

    /**
     * 流式专用线程池。
     *
     * <p>🔴 与 {@code ChatController} 共用 {@code streamExecutor}，绝不能退回
     * {@code traceExecutor}——后者承载带 500ms 硬超时的短查询，
     * 混入长阻塞的流式任务会让工具元数据集体超时（详见 {@link TraceExecutorConfig}）。
     */
    private final Executor streamExecutor;

    public InternalApiChatController(ApiChatService apiChatService,
                                     AgentConfigService agentConfigService,
                                     PythonAgentClientService pythonAgentClient,
                                     SseEventPublisher ssePublisher,
                                     @Qualifier(TraceExecutorConfig.STREAM_EXECUTOR_NAME) Executor streamExecutor) {
        this.apiChatService = apiChatService;
        this.agentConfigService = agentConfigService;
        this.pythonAgentClient = pythonAgentClient;
        this.ssePublisher = ssePublisher;
        this.streamExecutor = streamExecutor;
    }

    /**
     * 外部流式对话。
     *
     * 准备阶段同步执行：{@code agent_trace} 落库后才有 traceId 可下发 start 帧。
     * 重复 traceId 在此抛 40901。
     *
     * @param rawUserId  {@code X-User-Id} 头，必填，缺失/非法直接 40000
     *
     * <p>不接收 {@code X-Trace-Id} 形参：该头由 {@code TraceIdFilter} 解析校验后
     * 写进 {@code TraceIdContext}，此处取上下文即可。留一个未使用的参数会让人误以为
     * 它才是 traceId 的入口。
     */
    @Operation(summary = "外部 SDK 流式对话（SSE）",
            description = """
                    供核心 D 调用的对话入口，与 /conversations/chat 是同一套 SSE 协议（7 类事件），
                    但有五点差异：

                    1. 鉴权不同——必须带 X-Service-Token 与 X-User-Id 两个头。
                       X-User-Id 由核心 D 从 api_key.user_id 反查后填入，不接受请求体传值：
                       请求体由外部调用方控制，信它等于谁都能冒充他人消耗 token。
                    2. 入参是完整 messages 列表，最后一条 user 视为本轮输入（不是单个 content）。
                    3. 不落 conversation / message 表，只写 agent_trace，因此 start 帧里的
                       conversationId / messageId / seq 恒为 null 或 0。
                    4. 没有中断接口——调用方断开连接即视为停止。
                    5. 只跑正式发布版配置，草稿态不可用。

                    start 帧里的三个 id 恒空是刻意设计：不落 message 表就没有真实 messageId，
                    发一个临时雪花 id 会让 SDK 使用者误以为可以回查。""",
            parameters = {
                    // X-Service-Token 由 InternalAuthFilter 校验，不是方法参数，
                    // 不在这里声明就完全不会出现在文档里，调用方无从知道要带这个头。
                    @Parameter(name = "X-Service-Token", in = ParameterIn.HEADER, required = true,
                            description = "服务间令牌，值与服务端 AGENT_INTERNAL_TOKEN 一致。"
                                    + "缺失或错误直接 401，由 InternalAuthFilter 拦截，不会进到 Controller")
            })
    @PostMapping("/sdk-stream")
    public SseEmitter sdkStream(@RequestBody @Valid ApiChatRequestDTO req,
                                @Parameter(description = "调用方用户 id。核心 D 从 api_key.user_id 反查后填入，"
                                        + "不接受请求体传值；缺失或非数字返回 40000", required = true)
                                @RequestHeader(value = USER_ID_HEADER, required = false) String rawUserId) {
        Long userId = parseUserId(rawUserId);
        // 与响应头、日志、Python 侧必须是同一个 traceId
        String traceId = TraceIdContext.get();

        SseEmitter emitter = new SseEmitter(SSE_TIMEOUT_MS);

        // 铁律①：准备阶段（事务内），失败直接抛，由 GlobalExceptionHandler 转业务码
        ApiChatPrepare prep = apiChatService.begin(req, traceId, userId);

        // start 帧：🔴 三个 id 恒 null、assistantSeq 恒 0。不落 message 表就没有真实
        // messageId，发一个「临时雪花」会让 SDK 使用者以为能回查，比 null 更糟
        ssePublisher.sendStart(emitter, null, null, null, 0, prep.traceId());

        // 终态抢占权：整条流只能有一个责任方写终态
        StreamOutcome outcome = new StreamOutcome();

        // 🔴 三个回调必须在 streamExecutor.execute 之前注册。顺序反了会有「流已跑完、
        //    回调还没挂上」的窗口 → 客户端断开就没人写终态 → agent_trace 永久 RUNNING
        emitter.onError(ex -> {
            if (outcome.claim()) {
                log.warn("[api-chat] SSE 连接异常，补写终态 traceId={} reason={}",
                        prep.traceId(), ex.toString());
                safeFail(prep, ErrorCode.UPSTREAM_ERROR.getCode(), "SSE 连接异常：" + ex.getMessage());
                cancelledByCaller(prep);
            }
        });
        emitter.onTimeout(() -> {
            if (outcome.claim()) {
                log.warn("[api-chat] SSE 超时（{}ms），补写终态 traceId={}",
                        SSE_TIMEOUT_MS, prep.traceId());
                safeTimeout(prep);
                cancelledByCaller(prep);
            }
        });
        emitter.onCompletion(() -> {
            // 正常结束时流线程已 claim；此处只兜「emitter 未经流线程收尾」
            if (outcome.claim()) {
                log.warn("[api-chat] SSE 已关闭但未写终态，补写 traceId={}", prep.traceId());
                safeFail(prep, ErrorCode.UPSTREAM_ERROR.getCode(), "SSE 连接已关闭，流未正常结束");
                cancelledByCaller(prep);
            }
        });

        // 铁律②：流式期间【绝不开事务】，整段在异步线程里做 token 内存聚合
        try {
            streamExecutor.execute(() -> streamTo(emitter, prep, outcome));
        } catch (TaskRejectedException ex) {
            // 流式池饱和：先写终态（否则 agent_trace 永久 RUNNING），再下发 error 帧
            log.error("[api-chat] 流式线程池已满，拒绝本次请求 traceId={}", prep.traceId(), ex);
            if (outcome.claim()) {
                ssePublisher.sendError(emitter, ErrorCode.RATE_LIMITED.getCode(),
                        "服务繁忙，请稍后重试");
                safeFail(prep, ErrorCode.RATE_LIMITED.getCode(), "流式并发已达上限，请求被拒绝");
            }
            emitter.complete();
        }

        return emitter;
    }

    /**
     * 流式主循环，跑在异步线程，不占请求线程。
     *
     * 与 {@code ChatController#streamTo} 的差别：无 conversationId（历史由调用方自带，
     * 不查库）、无 userMessageId（不落 message 表）、无取消路径（调方断连即停止，
     * 走 {@code onError}/{@code onCompletion}）。
     *
     * @param outcome 终态抢占权，与三个 SSE 回调共享，谁先 claim 谁写终态
     */
    private void streamTo(SseEmitter emitter, ApiChatPrepare prep, StreamOutcome outcome) {
        // 内存聚合，绝不逐帧落库；这份缓冲只用于日志长度统计
        StringBuilder buffer = new StringBuilder();
        AgentRunSummary[] summary = {AgentRunSummary.empty()};

        try {
            // 🔴 conversationId 传 null：外部链路没有会话。Python 侧是 `if conversation_id:`
            // 假值判断，null 时该键整个不出现在检索请求体里（不是发 null），B 侧按字段缺失处理
            AgentRuntimeContext ctx = agentConfigService.buildContext(
                    prep.agentInfo(),
                    prep.history(),
                    prep.inputText(),
                    // D 的请求体无 variables，显式传空表（传 null 也能被 Python 兜底，但语义模糊）
                    Map.of(),
                    null,
                    null,
                    // 外部链路没有会话/消息，但 Agent 维度必须有：
                    // Python 拿它当 plugin_invocation.agent_id（NOT NULL）
                    prep.agentId());

            AgentRunRequestDTO runReq = new AgentRunRequestDTO(ctx, null, null);

            StreamCancelHandle[] handle = {StreamCancelHandle.NONE};

            handle[0] = pythonAgentClient.run(runReq, event -> {
                switch (event.type()) {
                    case SseEventType.TOKEN -> {
                        String text = str(event.data(), "text");
                        boolean reasoning = isReasoning(event.data());
                        // 🔴 reasoning=true 是思维链，推给前端但绝不累加进 buffer
                        //    （否则混进正文）。7 类事件是冻结契约，靠此标记位区分，不加第 8 类
                        if (!reasoning) {
                            buffer.append(text);
                        }
                        ssePublisher.sendToken(emitter, text, reasoning);
                    }
                    case SseEventType.TOOL_CALL -> ssePublisher.sendToolCall(emitter, event.data());
                    // 工具事件由核心 F/C 负责「先落对方表、再推 SSE」，此处只转发
                    case SseEventType.TOOL_RESULT -> ssePublisher.sendToolResult(emitter, event.data());
                    case SseEventType.REFERENCE -> ssePublisher.sendReference(emitter, event.data());
                    case SseEventType.DONE -> {
                        summary[0] = AgentRunSummary.from(event.data());
                        // 铁律③：终态单事务。可能已被 onError/onTimeout 抢先写过，
                        // 再写会把 FAILED/TIMEOUT 覆盖成 SUCCEEDED
                        if (outcome.claim()) {
                            // 🔴 必须就地兜住：本方法跑在 Reactor 的事件回调里，
                            //    外面 dispatch() 的 catch (Exception) 会把这里抛的一切吞掉。
                            //    异常一旦冒出去、claim 又已用掉，agent_trace 就永久 RUNNING。
                            //
                            // 🔴 done 帧必须等终态真的写成功之后再发：
                            //    提前发的话，一旦终态降级成 FAILED，SDK 已经收到 done、
                            //    认为本轮成功，而后台记的是一条 FAILED，两边永久不一致。
                            if (safeFinish(prep, buffer.toString(), summary[0])) {
                                ssePublisher.sendDone(emitter, event.data());
                            } else {
                                // 已降级成 FAILED。契约要求 done 与 error 只出现其一，
                                // done 既不发就必须发 error，否则 SDK 会一直等下一帧。
                                ssePublisher.sendError(emitter, ErrorCode.INTERNAL_ERROR.getCode(),
                                        "回答已生成，但保存失败，请稍后重试");
                            }
                        } else {
                            log.info("[api-chat] 终态已被回调抢先写入，跳过 finish traceId={}",
                                    prep.traceId());
                        }
                    }
                    case SseEventType.ERROR -> {
                        // 🔴 用 Python 给的 code，不要一律按 50201 兜：
                        //    上游能区分 50401（模型超时）与 50000（内部错误）
                        int code = intCode(event.data(), "code",
                                ErrorCode.UPSTREAM_ERROR.getCode());
                        String msg = str(event.data(), "message");
                        ssePublisher.sendError(emitter, code, msg);
                        if (outcome.claim()) {
                            safeFail(prep, code, msg);
                        }
                    }
                    default -> log.debug("[api-chat] 忽略未知事件类型 type={}", event.type());
                }
            });

            // 🔴 调用方断开后 run() 可能「正常返回」而非抛异常（dispose 直接结束流），
            //    走不到下面的 catch。终态可能已被 onCompletion 抢先写入，这里抢一次
            //    只为让 finally 的 complete() 不再重复补写，避免打出假告警。
            if (handle[0].isCancelled()) {
                log.info("[api-chat] 调用方已断开，流被取消 traceId={} 已聚合 {} 字符",
                        prep.traceId(), buffer.length());
                outcome.claim();
            }
        } catch (BusinessException ex) {
            if (outcome.claim()) {
                log.warn("[api-chat] 流式失败 code={} message={} traceId={}",
                        ex.getCode(), ex.getMessage(), prep.traceId());
                ssePublisher.sendError(emitter, ex.getCode(), ex.getMessage());
                safeFail(prep, ex.getCode(), ex.getMessage());
            }
        } catch (Exception ex) {
            if (outcome.claim()) {
                log.error("[api-chat] 流式异常 traceId={}", prep.traceId(), ex);
                ssePublisher.sendError(emitter, ErrorCode.INTERNAL_ERROR.getCode(),
                        ErrorCode.INTERNAL_ERROR.getMessage());
                safeFail(prep, ErrorCode.INTERNAL_ERROR.getCode(), ex.getMessage());
            }
        } finally {
            // 幂等：emitter 已关闭时重复 complete() 安全
            emitter.complete();
        }
    }

    /**
     * 调用方已经走了，别再让模型白跑。
     *
     * <p>本类注释原写「调用方靠断开连接停止」——但三个 SSE 回调此前只写终态、<b>不断流</b>，
     * 所以断开连接其实并不会让 Python 停止：Reactor 订阅还活着，模型会一直生成到
     * 自然结束或 {@code done.await} 的 305s 超时，白烧 token 并独占一个流式线程。
     *
     * <p>顺序与 {@code ChatController#stop} 一致：先落终态、再断流。
     * {@code cancelByTraceId} 对 null / 未知 traceId 安全返回 false，重复调用幂等。
     */
    private void cancelledByCaller(ApiChatPrepare prep) {
        try {
            boolean broken = pythonAgentClient.cancelByTraceId(prep.traceId());
            log.info("[api-chat] 调用方已断开，模型侧已断流={} traceId={}", broken, prep.traceId());
        } catch (Exception ex) {
            log.warn("[api-chat] 断流失败（终态已写）traceId={}", prep.traceId(), ex);
        }
    }

    /**
     * 写成功终态，异常就地兜住并转写失败终态。
     *
     * <p>同 {@code ChatController#safeFinish}：调用点在 Reactor 回调里，
     * 异常会被 {@code dispatch()} 吞掉，而 claim 已用掉 → 终态永久悬挂。
     *
     * <p>🔴 返回值不是装饰：调用方据它决定发 {@code done} 还是 {@code error}。
     * 返回 {@code false} 表示已降级成 FAILED，此时照旧发 done 会让 SDK
     * 以为本轮成功（不重试、不提示），而后台记的是一条 FAILED。
     *
     * @return true = SUCCEEDED 已落库；false = 已降级成 FAILED（或降级也失败）
     */
    private boolean safeFinish(ApiChatPrepare prep, String text, AgentRunSummary summary) {
        try {
            apiChatService.finish(prep, text, summary);
            return true;
        } catch (Exception ex) {
            log.error("[api-chat] 成功终态写入失败，转写失败终态 traceId={}", prep.traceId(), ex);
            // 🔴 返回值必须是 false，不能写 return safeFail(...)：
            //    两个方法的 boolean 语义不同——safeFail 返回「FAILED 是否写成功」，
            //    本方法要回答的是「SUCCEEDED 是否写成功」。降级成功时 safeFail 返回 true，
            //    透传出去会让调用方误以为成功终态已落库，照旧发 done 帧（即 N2）。
            safeFail(prep, ErrorCode.INTERNAL_ERROR.getCode(),
                    "终态写入失败：" + ex.getMessage());
            return false;
        }
    }

    /**
     * 写失败终态，绝不外抛。见 {@link #safeFinish}
     *
     * @return true = FAILED 确实落库；false = 连降级都失败，记录已悬挂
     */
    private boolean safeFail(ApiChatPrepare prep, Integer code, String message) {
        try {
            apiChatService.fail(prep, code, message);
            return true;
        } catch (Exception ex) {
            log.error("[api-chat] 🔴 终态写入失败，agent_trace 将永久 RUNNING，需人工修复 traceId={}",
                    prep.traceId(), ex);
            return false;
        }
    }

    /** 写超时终态，绝不外抛。见 {@link #safeFinish} */
    private void safeTimeout(ApiChatPrepare prep) {
        try {
            apiChatService.timeout(prep);
        } catch (Exception ex) {
            log.error("[api-chat] 🔴 超时终态写入失败，agent_trace 将永久 RUNNING，需人工修复 traceId={}",
                    prep.traceId(), ex);
        }
    }

    /**
     * 解析 {@code X-User-Id}。
     *
     * 必填，缺失直接 40000，不用哨兵值兜底：{@code agent_trace.user_id} 是 NOT NULL，
     * 哨兵值会写进流水表（{@code /usage} 凭空多出「用户 0」），还会让越权校验永远失败，
     * 排查时分不清「没传」还是「传错了」。
     */
    private Long parseUserId(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    USER_ID_HEADER + " 不能为空：该头由核心 D 从 api_key 反查后填入");
        }
        try {
            long v = Long.parseLong(raw.trim());
            if (v <= 0) {
                throw new BusinessException(ErrorCode.PARAM_INVALID,
                        USER_ID_HEADER + " 必须是正整数: " + raw);
            }
            return v;
        } catch (NumberFormatException ex) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    USER_ID_HEADER + " 格式非法（须为数字）: " + raw);
        }
    }

    private String str(Map<String, Object> data, String key) {
        if (data == null) {
            return null;
        }
        Object v = data.get(key);
        return v == null ? null : String.valueOf(v);
    }

    /**
     * 取整数业务码，缺失/非法时用兜底值。
     *
     * 上游发的是 JSON number，反序列化到 Map 后可能是 Integer / Long，
     * 也可能因为上游改写成字符串而变成 String，三种都认。
     */
    private int intCode(Map<String, Object> data, String key, int fallback) {
        if (data == null) {
            return fallback;
        }
        Object v = data.get(key);
        if (v instanceof Number n) {
            return n.intValue();
        }
        if (v != null) {
            try {
                return Integer.parseInt(String.valueOf(v).trim());
            } catch (NumberFormatException ignored) {
                // 非数字：上游发了个奇怪的码，用兜底值而不是抛出去打断收尾
            }
        }
        return fallback;
    }

    /**
     * 该 token 帧是否为推理模型的思考过程。
     *
     * 兼容布尔 true 与字符串 "true"：反序列化到 {@code Map<String,Object>} 时
     * 值类型取决于上游怎么写。
     */
    private boolean isReasoning(Map<String, Object> data) {
        if (data == null) {
            return false;
        }
        Object v = data.get("reasoning");
        return Boolean.TRUE.equals(v) || "true".equals(String.valueOf(v));
    }
}