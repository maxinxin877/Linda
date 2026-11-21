package com.minicoze.server.openapi.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.Result;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.openapi.AgentSseFrame;
import com.minicoze.server.openapi.ApiCallLogAspect;
import com.minicoze.server.openapi.ApiKeyContext;
import com.minicoze.server.openapi.dto.MessageDTO;
import com.minicoze.server.openapi.dto.RunRequestDTO;
import com.minicoze.server.openapi.service.AgentRunService;
import com.minicoze.server.openapi.service.ApiCallLogWriter;
import com.minicoze.server.openapi.vo.RunResponseVO;
import com.minicoze.server.security.TraceIdContext;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;

import java.io.IOException;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;


/**
 * Agent 运行接口（API Key 域），见接口文档 §2.1 / §2.2。
 *
 *  类上路径不要写 /api：context-path 已经是 /api，写了会变成 /api/api/v1/agents。
 * 真实路径 = /api + /v1/agents/**，正好落在 OpenApiSecurityConfig 的 securityMatcher 范围内，
 * 鉴权与限流自动生效，不用再改任何安全配置。
 *
 * 🔑 /run 与 /stream 共用同一个 AgentRunService：
 * /run 只是把帧聚合成 JSON，不是另一条链路。
 */
@Tag(name = "agent run ", description = "agent同步运行与流式运行")
@RestController
@RequestMapping("/v1/agents")
public class AgentRunController {
    //SLF4日志对象
    private static final Logger log = LoggerFactory.getLogger(AgentRunController.class);
    //sse流式输出超时（SseEmitter 对客户端的超时，与 service 里对上游 E 的 stream-timeout-ms 是两回事）
    private static final long STREAM_TIMEOUT_MS = 300_000L;
    //sse心跳
    private static final long HEART_INTERVAL_SECONDS = 15L;
    //业务帧上限。只计tool_call/tool_result/reference
    private static final int MAX_BUSINESS_FRAMES = 200;
    //messages 内容总字符上限（含 system），见架构文档 §6.2 v2.6 入参约定
    private static final int MAX_CONTENT_CHARS = 32_000;
    private static final Set<String> BUSINESS_FRAME_TYPES = Set.of("tool_call", "tool_result", "reference");
    private final AgentRunService agentRunService;
    private final ObjectMapper objectMapper;

    private final ApiCallLogWriter apiCallLogWriter;

    /**
     * 同步 /run 的聚合超时（毫秒）。
     *
     * <p>原本硬编码 60 秒，长文档分析 / 多轮检索场景不够用又改不了。
     * 改成配置项后默认值仍是 60000 —— **默认值不要动**，它是对外契约的一部分，
     * 改了会让既有调用方的超时预期跟着变。
     */
    private final long runTimeoutMs;

    public AgentRunController(AgentRunService agentRunService,
                              ObjectMapper objectMapper,
                              ApiCallLogWriter apiCallLogWriter,
                              @Value("${minicoze.core-e.run-timeout-ms:60000}") long runTimeoutMs) {
        this.agentRunService = agentRunService;
        this.objectMapper = objectMapper;
        this.apiCallLogWriter = apiCallLogWriter;
        this.runTimeoutMs = runTimeoutMs;
    }

    //心跳用的共享调度器，线程是daemon，不堵塞jvm退出
    private final ScheduledExecutorService heartbearScheduler =
            Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "sse-heartbeat");
                t.setDaemon(true);
                return t;
            });


    // ==================== §2.1 同步 ====================

    /**
     *
     * 1. 鉴权拿到 userId（主线程）
     * 2. 调用 agentRunService.stream 拿到 Flux 帧流（Mock 或者真实上游）
     * 3. reduce + RunAggregator 逐帧解析收集
     * 4. block () 阻塞等到流 complete
     * 5. 拼成 RunResponseVO 返回 JSON 给调用方
     */
    @Operation(summary = "同步运行 Agent", description = "内部以流方式执行，在服务端聚合成 JSON 返回。地址带 agentId 的旧写法仍可用")
    @PostMapping("/{agentId}/run")
    public Result<RunResponseVO> run(@PathVariable String agentId,
                                     @Valid @RequestBody RunRequestDTO request
    ) {
        // 路径变量非法是调用方问题，必须落到 40000；不校验会在下游 parseLong 处抛
        // NumberFormatException，被全局兜底成 50000，让调用方误以为服务端故障
        parseAgentId(agentId);
        checkScope(agentId);
        return doRun(agentId, request);
    }

    /**
     * 同步运行：智能体由 API Key 的授权范围决定，地址里不拼 agentId。
     *
     * <p>这是推荐写法 —— 一把 Key 绑一个智能体，调用方不必知道也不必关心
     * 智能体 ID，换智能体只需换 Key。
     */
    @Operation(summary = "同步运行 Agent（由 API Key 绑定智能体）",
            description = "智能体取自 API Key 的授权范围，地址不带 agentId")
    @PostMapping("/run")
    public Result<RunResponseVO> runBoundAgent(@Valid @RequestBody RunRequestDTO request) {
        return doRun(resolveBoundAgentId(), request);
    }

    /**
     * 同步执行主体。带 ID 与不带 ID 两个入口共用，避免两份逻辑走偏。
     */
    private Result<RunResponseVO> doRun(String agentId, RunRequestDTO request) {
        Long userId = requireUserId();
        //在请求线程上取
        String traceId = TraceIdContext.get();
        // 入参规范化：总长度校验 + 多条 system 合并（架构文档 §6.2 v2.6 约定）
        RunRequestDTO normalized = normalize(request);
        //调用上流拿到帧
        Flux<AgentSseFrame> upstream = agentRunService.stream(userId, agentId, normalized)
                .timeout(Duration.ofMillis(runTimeoutMs))
                .onErrorMap(TimeoutException.class,
                        ex -> new BusinessException(ErrorCode.AGENT_TIMEOUT,
                                "上游 " + runTimeoutMs + "ms 未返回完整结果"));
        RunAggregator aggregator = new RunAggregator(objectMapper, agentId, traceId);
        try {
            RunResponseVO vo = upstream.reduce(aggregator, RunAggregator::accept)
                    .map(RunAggregator::toVO)
                    .block();
            return Result.success(vo);
        } finally {
            // 上游 traceId 只在帧里出现，写进 request 由切面落 upstream_trace_id。
            //  必须放 finally：失败时更需要它 —— 排障要拿它去对核心 E 的日志
            exposeUpstreamTraceId(aggregator.upstreamTraceId());
        }
    }

    // ==================== 2.2流式 ====================

    /**
     * 1. 鉴权拿到 userId（主线程）
     * 2. 设置 SSE 响应头，创建 SseEmitter，启动 15s 心跳
     * 3. subscribe 上游 Flux
     * - 收到帧：直接 event+data 下发，**不解析 json**
     * - 业务帧计数，超过 200 强制断流
     * 4. 注册 cleanup：完成 / 异常 / 超时的时候，取消上游、停心跳
     * 5. 返回 SseEmitter，异步长连接持续推送直到 done 帧
     */
    @Operation(summary = "流式运行agent", description = "sse,帧格式event/data，done为结束标志。地址带 agentId 的旧写法仍可用")
    @PostMapping(value = "/{agentId}/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@PathVariable String agentId,
                             @Valid @RequestBody RunRequestDTO request,
                             HttpServletRequest httpRequest,
                             HttpServletResponse response) {
        //  必须在 writeSseHeaders 之前校验：一旦写成 text/event-stream，
        // 再抛异常就只能返回 JSON 体 + SSE 的 Content-Type，客户端解析会错乱
        parseAgentId(agentId);
        checkScope(agentId);
        return doStream(agentId, request, httpRequest, response);
    }

    /**
     * 流式运行：智能体由 API Key 的授权范围决定，地址里不拼 agentId。
     */
    @Operation(summary = "流式运行 Agent（由 API Key 绑定智能体）",
            description = "智能体取自 API Key 的授权范围，地址不带 agentId")
    @PostMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter streamBoundAgent(@Valid @RequestBody RunRequestDTO request,
                                       HttpServletRequest httpRequest,
                                       HttpServletResponse response) {
        // 解析绑定智能体也要在写 SSE 头之前：失败时才能返回正常的 JSON 错误体
        return doStream(resolveBoundAgentId(), request, httpRequest, response);
    }

    /**
     * 流式执行主体。带 ID 与不带 ID 两个入口共用。
     */
    private SseEmitter doStream(String agentId, RunRequestDTO request,
                                HttpServletRequest httpRequest,
                                HttpServletResponse response) {
        Long userId = requireUserId();
        RunRequestDTO normalized = normalize(request);
        String traceId = TraceIdContext.get();
        writeSseHeaders(response);

        // 切面已落占位行，只把主键取出来；异步收尾必须在回调里做，不能靠切面
        Long logId = httpRequest == null
                ? null
                : (Long) httpRequest.getAttribute(ApiCallLogAspect.ATTR_LOG_ID);
        final long startMs = System.currentTimeMillis();
        final AtomicInteger finalStatus = new AtomicInteger(200);
        final AtomicReference<String> finalErrorCode = new AtomicReference<>();

        SseEmitter emitter = new SseEmitter(STREAM_TIMEOUT_MS);
        //原子int：统计收到的业务帧数量
        AtomicInteger businessFrames = new AtomicInteger();
        //保存flux订阅句柄disponable，可u随时取消上游流
        AtomicReference<Disposable> upstreamRef = new AtomicReference<>();
        //保存定时心跳任务句柄，可以随时取消心跳句柄
        AtomicReference<ScheduledFuture<?>> heartbeatRef = new AtomicReference<>();
        //收尾只做一次：onCompletion / onError / onTimeout / 同步流兜底 都会触发 cleanup
        AtomicBoolean closed = new AtomicBoolean(false);
        //上游 traceId：只在 start 帧里出现，收尾时落 upstream_trace_id
        AtomicReference<String> upstreamTraceIdRef = new AtomicReference<>();
        //停止心跳+关上游+补齐日志
        Runnable cleanup = () -> {
            if (!closed.compareAndSet(false, true)) {
                return;
            }
            ScheduledFuture<?> h = heartbeatRef.get();
            if (h != null) {
                h.cancel(true);
            }

            Disposable d = upstreamRef.get();
            if (d != null) {
                d.dispose();
            }

            // 客户端断连也必须收尾，否则漏记、日配额偏小
            //  流式路径刻意不解析 done 帧取 token：纯透传，token 用量留给二期计费补
            if (logId != null) {
                apiCallLogWriter.finish(logId, new ApiCallLogWriter.Finish(
                        finalStatus.get(), null, null, null, null,
                        (int) (System.currentTimeMillis() - startMs),
                        finalErrorCode.get(),
                        upstreamTraceIdRef.get()));
            }
        };

        //  三个回调必须注册在 subscribe 之前：
        // Mock 是同步流（无延迟），subscribe 那一刻就全部跑完并 complete，
        // 之后再注册的 onCompletion 永远不会触发，占位行会一直停在"未落定"。
        emitter.onCompletion(cleanup);
        emitter.onError(e -> {
            finalStatus.set(500);
            finalErrorCode.set("50000");
            cleanup.run();
        });
        emitter.onTimeout(() -> {
            // 响应头已发出，改不了 HTTP 状态码，只能降级成 error 帧
            finalStatus.set(504);
            finalErrorCode.set(String.valueOf(ErrorCode.AGENT_TIMEOUT.getCode()));
            sendError(emitter, ErrorCode.AGENT_TIMEOUT, "流式响应 300s 超时", traceId);
            cleanup.run();
        });

        //注册定时心跳任务
        /**
         * 拿到定时池线程heartbearScheduler，
         * 调用scheduleAtFixedRate提交一个定时任务：定时往sse推heatbeat注释帧
         * 线程池接收任务，开始计时调度，任务注册完成
         * 把返回的ScheduledFuture放到原子引用heartbeatRef保存，方便后续取消
         */
        heartbeatRef.set(heartbearScheduler.scheduleAtFixedRate(() -> sendQuietly(emitter, SseEmitter.event().comment("heartbeat")),
                HEART_INTERVAL_SECONDS, HEART_INTERVAL_SECONDS, TimeUnit.SECONDS
        ));

        //subscribe订阅flux流
        Disposable disponable = agentRunService.stream(userId, agentId, normalized)
                .timeout(Duration.ofMillis(STREAM_TIMEOUT_MS))
                .subscribe(

                        //1.next，收到每一条帧时触发。
                        //是业务帧计数+1，超过200上限发送erro帧关闭sse链接，return不再处理
                        //不是业务帧构造sse事件：event=帧类型，data=json字符串发送出去
                        frame -> {
                            // 只解析 start / error 两帧取 traceId，其余帧仍然零解析透传
                            String e = frame.event();
                            if (upstreamTraceIdRef.get() == null
                                    && ("start".equals(e) || "error".equals(e))) {
                                upstreamTraceIdRef.set(parseTraceId(frame.json()));
                            }
                            if (BUSINESS_FRAME_TYPES.contains(frame.event()) && businessFrames.incrementAndGet() > MAX_BUSINESS_FRAMES) {
                                // 账本要记成失败，否则这单会被当成功计入配额、也查不到问题
                                finalStatus.set(504);
                                finalErrorCode.set(String.valueOf(ErrorCode.STREAM_TOO_LONG.getCode()));
                                sendError(emitter, ErrorCode.STREAM_TOO_LONG, "单次响应业务帧超过上限，已经强制断流", traceId);
                                cleanup.run();
                                emitter.complete();
                                return;
                            }
                            sendQuietly(emitter, SseEmitter.event().name(frame.event()).data(frame.json()));
                        },
                        //2.error:上游异常终止
                        err -> {
                            ErrorCode code = err instanceof TimeoutException
                                    ? ErrorCode.AGENT_TIMEOUT
                                    : ErrorCode.UPSTREAM_ERROR;
                            finalStatus.set(err instanceof TimeoutException ? 504 : 502);
                            finalErrorCode.set(String.valueOf(code.getCode()));
                            sendError(emitter, code, "上游执行失败：" + err.getMessage(), traceId);
                            cleanup.run();
                            emitter.complete();
                        },
                        //3.complete:上游正常跑完。 必须自己 cleanup，不能只写 emitter::complete
                        () -> {
                            cleanup.run();
                            emitter.complete();
                        }
                );
        upstreamRef.set(disponable);

        // 同步流兜底：subscribe 返回时流已结束（Mock 无延迟就是这样）。
        // 上面 onComplete 已经 cleanup 过，靠 closed 拦住重复执行。
        if (disponable.isDisposed()) {
            cleanup.run();
        }

        return emitter;
    }


    // ==================== 私有方法 ====================

    /**
     * 取 API Key 绑定的智能体 ID —— 「地址不带 agentId」这条路径靠它确定调谁。
     *
     * <p>Key 没绑智能体（scope.agents = ["*"]）时无法确定调哪个，
     * 这时明确报错并指出替代写法，而不是随便挑一个智能体跑 —— 那会调错对象。
     */
    private String resolveBoundAgentId() {
        ApiKeyContext.Identity identity = ApiKeyContext.current();
        if (identity == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "缺少 API Key 身份");
        }
        String bound = identity.scope() == null ? null : identity.scope().boundAgentId();
        if (bound == null) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "该 API Key 未绑定智能体，请改用 POST /v1/agents/{agentId}/run，或在「API Key」页重新绑定智能体");
        }
        return bound;
    }

    /**
     * 校验这把 Key 有没有权限调用该智能体。
     *
     * <p>返回 40400 而不是 40300：调用方不该从错误码里反推「这个智能体存不存在」，
     * 「不存在」和「无权访问」对外必须长得一样。
     */
    private void checkScope(String agentId) {
        ApiKeyContext.Identity identity = ApiKeyContext.current();
        if (identity == null || identity.scope() == null) {
            // 不在 API Key 通道（内部调用）不做范围校验
            return;
        }
        if (!identity.scope().allows(agentId)) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "智能体不存在或该 API Key 无权访问");
        }
    }

    /**
     * 入参规范化，对应架构文档 §6.2 的 v2.6 约定：
     * 
     *   messages 最多 50 条（含 system）—— 条数由 DTO 上的 {@code @Size} 兜住，这里只补总长
     *   content 总字符 ≤ 32K，超限返 {@code 40000}
     *   多条 system 按出现顺序以 {@code \n\n} 拼接成一条（不覆盖、不取最后一条）
     * 
     *
     *  为什么必须合并：核心 E 会把 system 抽出来拼到 Agent 配置的 systemPrompt 之后，
     * 散落多条会变成多条 system 消息，部分模型端点直接 400。
     *  为什么合并后要挪到末尾：E 约定「最后一条 user 之后只允许 system」。
     */
    private RunRequestDTO normalize(RunRequestDTO request) {
        List<MessageDTO> source = request.messages();
        if (source == null || source.isEmpty()) {
            return request;
        }

        int totalChars = 0;
        StringBuilder system = new StringBuilder();
        List<MessageDTO> merged = new ArrayList<>(source.size());
        for (MessageDTO m : source) {
            String content = m.content() == null ? "" : m.content();
            totalChars += content.length();
            if ("system".equalsIgnoreCase(m.role())) {
                if (system.length() > 0) {
                    system.append("\n\n");
                }
                system.append(content);
            } else {
                merged.add(m);
            }
        }

        if (totalChars > MAX_CONTENT_CHARS) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "messages 内容总长度不能超过 " + MAX_CONTENT_CHARS + " 字符");
        }

        if (system.length() > 0) {
            merged.add(new MessageDTO("system", system.toString()));
        }
        return new RunRequestDTO(merged, request.stream(), request.temperature(), request.maxTokens());
    }

    /**
     * 从 start 帧里取上游 traceId；解析失败返回 null，不拖垮主链路。
     */
    private String parseTraceId(String json) {
        try {
            return objectMapper.readTree(json).path("traceId").asText(null);
        } catch (Exception ex) {
            log.debug("[agent-run] start 帧解析 traceId 失败, msg={}", ex.getMessage());
            return null;
        }
    }

    /**
     * 把上游 traceId 挂到 request 上，切面收尾时读出来落 {@code upstream_trace_id}。
     */
    private void exposeUpstreamTraceId(String upstreamTraceId) {
        if (upstreamTraceId == null || upstreamTraceId.isBlank()) {
            return;
        }
        ServletRequestAttributes attrs = (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
        if (attrs != null && attrs.getRequest() != null) {
            attrs.getRequest().setAttribute(ApiCallLogAspect.ATTR_UPSTREAM_TRACE_ID, upstreamTraceId);
        }
    }

    /**
     * 解析路径上的 agentId。
     *
     * 非数字属于调用方错误，报 40000；若放任下游 Long.parseLong 抛异常，
     * 会被全局兜底成 50000（服务器内部错误），调用方会误判为服务端故障并重试。
     */
    private long parseAgentId(String agentId) {
        try {
            return Long.parseLong(agentId);
        } catch (NumberFormatException e) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "agentId 必须是数字");
        }
    }

    /**
     * 取 Key 归属的 userId。
     *
     *  必须在这里取：下游 subscribe 回调跑在 reactor 线程，
     * ThreadLocal 不跨线程传递，那时候读 ApiKeyContext 是 null。
     */
    private Long requireUserId() {
        Long userId = ApiKeyContext.currentUserId();
        if (userId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "未通过 API Key 鉴权");
        }
        return userId;
    }

    /**
     * SSE 四件套响应头，缺一不可
     */
    private void writeSseHeaders(HttpServletResponse response) {
        response.setContentType(MediaType.TEXT_EVENT_STREAM_VALUE + ";charset=UTF-8");
        response.setHeader("Cache-Control", "no-cache, no-transform");
        //  不要手动写 Connection: keep-alive —— HTTP/1.1 默认就是 keep-alive，Tomcat 自己管。
        // 注意：curl 报 (18) transfer closed with outstanding read data remaining 与本处无关，
        // 真因是安全链在 ASYNC 派发上又做了一次授权，见 OpenApiSecurityConfig 里的说明。
        response.setHeader("X-Accel-Buffering", "no");
    }

    /**
     * 发帧失败只记日志：客户端已断开时再抛异常没有意义
     */
    private void sendQuietly(SseEmitter emitter, SseEmitter.SseEventBuilder event) {
        try {
            emitter.send(event);
        } catch (IOException | IllegalStateException ex) {
            log.debug("[agent-run] send sse frame failed, msg={}", ex.getMessage());
        }
    }

    /**
     * error 帧：响应头已发出后出错，只能降级为帧、不再改 HTTP 状态码
     */
    private void sendError(SseEmitter emitter, ErrorCode errorCode, String message, String traceId) {
        ObjectNode data = objectMapper.createObjectNode();
        data.put("code", errorCode.getCode());
        data.put("message", message);
        data.put("traceId", traceId);
        sendQuietly(emitter, SseEmitter.event().name("error").data(data.toString()));
    }

    // ==================== /run 的帧聚合器 ====================

    /**
     * 把 SSE 帧流聚合成 /run 的响应体，见接口文档 §2.1 的字段来源表。
     *
     * 只有这里才解析帧内容；/stream 是原样透传、零解析。
     */
    static final class RunAggregator {
        private final ObjectMapper objectMapper;
        private final String agentId;
        private final String traceId;

        private String messageId;
        /** 上游链路 id，来自 start 帧；对外 traceId 是另一个值，两者不可互换 */
        private String upstreamTraceId;
        private final StringBuilder content = new StringBuilder();
        private final List<RunResponseVO.ReferenceVO> references = new ArrayList<>();
        private final Map<String, RunResponseVO.ToolCallVO> toolCalls = new LinkedHashMap<>();
        private RunResponseVO.UsageVO usage;

        RunAggregator(ObjectMapper objectMapper, String agentId, String traceId) {
            this.objectMapper = objectMapper;
            this.agentId = agentId;
            this.traceId = traceId;
        }

        RunAggregator accept(AgentSseFrame frame) {
            JsonNode node;
            try {
                node = objectMapper.readTree(frame.json());
            } catch (Exception ex) {
                // 单帧解析失败不拖垮整条链路
                log.warn("[agent-run] 帧解析失败，已跳过。event={}, msg={}", frame.event(), ex.getMessage());
                return this;
            }
            switch (frame.event()) {
                case "start" -> {
                    messageId = node.path("messageId").asText(null);
                    // 上游 traceId 只在这一帧出现，不取就永远丢了（见架构文档 §7.2）
                    upstreamTraceId = node.path("traceId").asText(null);
                }
                case "token" -> content.append(node.path("delta").asText(""));
                case "tool_call" -> {
                    String id = node.path("toolCallId").asText();
                    toolCalls.put(id, new RunResponseVO.ToolCallVO(
                            id, node.path("toolName").asText(null), null, null, null));
                }
                case "tool_result" -> {
                    String id = node.path("toolCallId").asText();
                    RunResponseVO.ToolCallVO prev = toolCalls.get(id);
                    String name = prev == null ? null : prev.toolName();
                    toolCalls.put(id, new RunResponseVO.ToolCallVO(
                            id,
                            name,
                            node.path("status").asText(null),
                            node.path("resultPreview").asText(null),
                            node.path("durationMs").asInt()));
                }
                case "reference" -> references.add(new RunResponseVO.ReferenceVO(
                        node.path("index").asInt(),
                        node.path("docName").asText(null),
                        node.path("chunkId").asText(null),
                        node.path("score").asDouble(),
                        node.path("snippet").asText(null)));
                case "done" -> {
                    // done 的 messageId 更权威，覆盖 start 的
                    messageId = node.path("messageId").asText(messageId);
                    usage = new RunResponseVO.UsageVO(
                            node.path("promptTokens").asInt(),
                            node.path("completionTokens").asInt(),
                            node.path("totalTokens").asInt(),
                            node.path("ttftMs").asInt(),
                            node.path("durationMs").asInt());
                }
                case "error" -> {
                    // 错误帧也带 traceId（D 侧降级生成的），失败场景排障全靠它
                    upstreamTraceId = node.path("traceId").asText(upstreamTraceId);
                    // 上游降级成 error 帧时，/run 不能静默返回空内容
                    int upstreamCode = node.path("code").asInt(ErrorCode.UPSTREAM_ERROR.getCode());
                    String upstreamMessage = node.path("message").asText("上游执行失败");
                    // 上游业务码本身携带「谁的错」：40400 不可重试，5xx 可重试。
                    // 一律压成 50201 会让调用方与 SDK 的重试策略失去判断依据，
                    // 排障也只能靠正则从 message 里抠数字。能映射就映射，映射不了才降级。
                    ErrorCode mapped = ErrorCode.fromCode(upstreamCode);
                    throw new BusinessException(mapped != null ? mapped : ErrorCode.UPSTREAM_ERROR,
                            upstreamMessage);
                }
                default -> {
                    // 未知帧类型：透传策略下不应出现，忽略即可
                }
            }
            return this;
        }

        String upstreamTraceId() {
            return upstreamTraceId;
        }

        RunResponseVO toVO() {
            references.sort(Comparator.comparingInt(r -> r.index() == null ? 0 : r.index()));
            return new RunResponseVO(
                    messageId,
                    agentId,
                    content.toString(),
                    references,
                    new ArrayList<>(toolCalls.values()),
                    usage,
                    this.traceId);
            // requestId = 对外 traceId，Result 也会自动带一份
        }
    }
}


