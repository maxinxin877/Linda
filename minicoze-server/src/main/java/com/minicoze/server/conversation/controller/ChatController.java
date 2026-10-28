package com.minicoze.server.conversation.controller;

import java.util.Map;
import java.util.concurrent.Executor;

import com.minicoze.server.security.TraceIdContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.constant.SseEventType;
import com.minicoze.server.common.Result;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.common.model.AgentRuntimeContext;
import com.minicoze.server.conversation.dto.AgentRunRequestDTO;
import com.minicoze.server.conversation.dto.ChatRequestDTO;
import com.minicoze.server.conversation.dto.StopChatRequestDTO;
import com.minicoze.server.conversation.service.AgentConfigService;
import com.minicoze.server.conversation.service.AgentRunSummary;
import com.minicoze.server.conversation.service.ChatPrepare;
import com.minicoze.server.conversation.service.ChatService;
import com.minicoze.server.conversation.service.MessageService;
import com.minicoze.server.conversation.service.PythonAgentClientService;
import com.minicoze.server.conversation.service.SseEventPublisher;
import com.minicoze.server.conversation.service.StreamCancelHandle;
import com.minicoze.server.security.CurrentUserHolder;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

/**
 * 流式对话入口（SSE）。
 *
 * 链路 A 用 SSE（浏览器↔Java）。前端用 fetch + ReadableStream 读，
 * 不能用 EventSource——后者只支持 GET，无法携带请求体。
 *
 * context-path 是 /api，本类 {@code @RequestMapping("/conversations")}
 * 对外实际是 POST /api/conversations/chat。再写 /api 就成了 /api/api。
 */
@Tag(name = "对话-流式对话", description = "发起 SSE 流式对话与中断。浏览器侧需用 fetch + ReadableStream 读取")
@RestController
@RequestMapping("/conversations")
public class ChatController {

    private static final Logger log = LoggerFactory.getLogger(ChatController.class);

    /** SseEmitter 超时，与 Python 侧 timeoutSeconds（300s）对齐 */
    private static final long SSE_TIMEOUT_MS = 300_000L;

    private final ChatService chatService;
    private final MessageService messageService;
    private final AgentConfigService agentConfigService;
    private final PythonAgentClientService pythonAgentClient;
    private final SseEventPublisher ssePublisher;
    private final Executor traceExecutor;

    public ChatController(ChatService chatService,
                          MessageService messageService,
                          AgentConfigService agentConfigService,
                          PythonAgentClientService pythonAgentClient,
                          SseEventPublisher ssePublisher,
                          @Qualifier("traceExecutor") Executor traceExecutor) {
        this.chatService = chatService;
        this.messageService = messageService;
        this.agentConfigService = agentConfigService;
        this.pythonAgentClient = pythonAgentClient;
        this.ssePublisher = ssePublisher;
        this.traceExecutor = traceExecutor;
    }

    /**
     * POST /api/conversations/chat 流式对话（唯一入口）。
     *
     * 准备阶段必须同步执行：三张表落库完成后才能下发 start 帧，
     * 放到异步线程里前端会先拿到空连接再等 id。重复 traceId 在此抛 40901。
     *
     * <p>本方法不接收 {@code X-Trace-Id} 形参：请求头由 {@code TraceIdFilter}
     * 统一解析（含格式校验与兜底重生成），上下文里已是合法值，再声明一个参数
     * 只会拿到未经使用、易被误读为「入口源」的副本。
     */
    @Operation(summary = "流式对话（SSE）",
            description = """
                    发起一轮对话，以 Server-Sent Events 逐帧返回。浏览器必须用
                    fetch + ReadableStream 读取，不能用 EventSource（它只支持 GET，带不了请求体）。

                    响应是 text/event-stream，共 7 类事件，按以下顺序可能出现：
                    start（Java 发，携带 conversationId / messageId / seq，落库后才有，故必为首帧）
                    → token（增量文本，reasoning=true 表示推理模型的思维链，用于展示但不入库）
                    → tool_call / tool_result（工具调用与结果）
                    → reference（知识库引用）
                    → done 或 error（二者只出现其一，表示本轮结束）

                    时间字段说明：7 类事件里没有任何日期时间字符串，
                    耗时一律是整数毫秒（durationMs 总耗时、ttftMs 首 token 耗时）。

                    conversationId 可空即「延迟创建」：首轮不传，服务端新建会话并在 start 帧下发 id，
                    后续必须带上。重复 traceId 返回 40901，会话不存在或无权返回 40400。""")
    @PostMapping("/chat")
    public SseEmitter chat(@RequestBody @Valid ChatRequestDTO req) {
        Long userId = CurrentUserHolder.requireUserId();
        // traceId 已由 TraceIdFilter 解析并写入上下文
        String traceId = TraceIdContext.get();

        SseEmitter emitter = new SseEmitter(SSE_TIMEOUT_MS);

        // 铁律①：准备阶段（事务内），失败直接抛，由 GlobalExceptionHandler 转业务码
        ChatPrepare prep = chatService.prepare(req, traceId, userId);

        // start 帧：conversationId 在此首次下发
        ssePublisher.sendStart(emitter, prep.conversationId(), prep.userMessageId(),
                prep.assistantMessageId(), prep.assistantSeq(), prep.traceId());

        // 抢占权：整条流只能有一个责任方写终态，否则会留下 trace=RUNNING /
        // message=STREAMING 的残留，且没有任何定时任务清理它们
        StreamOutcome outcome = new StreamOutcome();

        // 三个回调缺一个就有一条路径漏写终态。回调里 partialText 传空串：
        // 聚合缓冲在流线程内，回调线程取不到；此时连接已断，内容也无人可见
        emitter.onError(ex -> {
            if (outcome.claim()) {
                log.warn("[chat] SSE 连接异常，补写终态 traceId={} reason={}",
                        prep.traceId(), ex.toString());
                chatService.fail(prep, "", ErrorCode.UPSTREAM_ERROR.getCode(),
                        "SSE 连接异常：" + ex.getMessage());
            }
        });
        emitter.onTimeout(() -> {
            if (outcome.claim()) {
                log.warn("[chat] SSE 超时（{}ms），补写终态 traceId={}",
                        SSE_TIMEOUT_MS, prep.traceId());
                chatService.timeout(prep, "");
            }
        });
        emitter.onCompletion(() -> {
            // 正常结束时流线程已 claim，此处空转；只有「emitter 未经流线程收尾」才生效
            if (outcome.claim()) {
                log.warn("[chat] SSE 已关闭但未写终态，补写 traceId={}", prep.traceId());
                chatService.fail(prep, "", ErrorCode.UPSTREAM_ERROR.getCode(),
                        "SSE 连接已关闭，流未正常结束");
            }
        });

        // 铁律②：流式期间【绝不开事务】，整段在异步线程里做 token 内存聚合
        traceExecutor.execute(() -> streamTo(emitter, prep, req, outcome));

        return emitter;
    }

    /**
     * 流式主循环：在异步线程执行，不占用请求线程
     *
     * @param outcome 终态抢占权，与三个 SSE 回调共享。谁先 claim 谁负责写终态
     */
    private void streamTo(SseEmitter emitter, ChatPrepare prep, ChatRequestDTO req,
                          StreamOutcome outcome) {
        // 内存聚合，绝不逐帧落库——逐 token 写库会把一次流式变成上千次写
        StringBuilder buffer = new StringBuilder();
        AgentRunSummary[] summary = {AgentRunSummary.empty()};

        // 🔴 取消句柄必须在外层持有：abort 从另一个线程打断流后，
        //    这里要靠它区分「用户主动停止」与「上游故障」，处理方式完全不同
        StreamCancelHandle[] handle = {StreamCancelHandle.NONE};

        try {
            // 先取轮数再查历史（顺序不可换）。轮数来自 prepare 阶段查好的
            // agent_version.history_turns，此处不回查核心 A。
            int historyTurns = agentConfigService.historyTurns(prep.agentInfo());

            AgentRuntimeContext ctx = agentConfigService.buildContext(
                    prep.agentInfo(),
                    historyOf(prep.conversationId(), historyTurns, prep.traceId()),
                    // 🔴 用 userContent 不用 firstUserText：后者只有 30 字（标题素材），
                    //    当输入传给模型会静默截断超长提问
                    prep.userContent(),
                    req.variables(),
                    // 透传给 Python 供知识库检索写 retrieve_trace.conversation_id
                    // （RAG §2.12 双通道：头走 trace_id，body 走 conversation_id）。
                    // 保持 Long 不转字符串：服务端间内部契约，不过浏览器、无 JS 精度问题。
                    prep.conversationId(),
                    // 本轮 user 消息 id：Python 只做透传，工具调用回填
                    // plugin_invocation / workflow_run 的 message_id。落库归核心 F/C。
                    // 🔴 用 user 不用 assistant：工具流水要回答「哪一轮提问触发了它」，
                    //    assistant 占位 id 只在流末 UPDATE 和 start 帧里有意义。
                    prep.userMessageId(),
                    // 🔴 agentId 必传：Python 拿它当工具调用的归属列
                    //    （plugin_invocation.agent_id NOT NULL），缺了插件/工作流 100% 失败
                    prep.agentId());

            AgentRunRequestDTO runReq = new AgentRunRequestDTO(ctx, null, null);

            handle[0] = pythonAgentClient.run(runReq, event -> {
                switch (event.type()) {
                    case SseEventType.TOKEN -> {
                        String text = str(event.data(), "text");
                        boolean reasoning = isReasoning(event.data());
                        // 🔴 reasoning=true 是推理模型的思维链，推给前端显示但
                        // 绝不累加进 buffer——否则会混进 message.content 落库，
                        // 用户刷新后看到「思考过程 + 答案」的拼接体。
                        // 7 类事件是冻结契约，思维链靠此标记位区分，不新增事件类型。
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
                        ssePublisher.sendDone(emitter, event.data());
                        // 铁律③：终态单事务。可能已被 onError/onTimeout 抢先写过终态，
                        // 此时再写会把 ABORTED/FAILED 覆盖成 SUCCEEDED
                        if (outcome.claim()) {
                            chatService.finish(prep, buffer.toString(), summary[0]);
                        } else {
                            log.info("[chat] 终态已被回调抢先写入，跳过 finish traceId={}", prep.traceId());
                        }
                    }
                    case SseEventType.ERROR -> {
                        // 🔴 用 Python 给的 code，不要一律按 50201 兜：上游能区分
                        //    50401（模型超时）与 50000（内部错误），硬编码会让前端
                        //    看到的诊断方向是错的。
                        int code = intCode(event.data(), "code",
                                ErrorCode.UPSTREAM_ERROR.getCode());
                        String msg = str(event.data(), "message");
                        ssePublisher.sendError(emitter, code, msg);
                        if (outcome.claim()) {
                            chatService.fail(prep, buffer.toString(), code, msg);
                        }
                    }
                    default -> log.debug("[chat] 忽略未知事件类型 type={}", event.type());
                }
            });

            // 🔴 取消后 run() 可能「正常返回」而不是抛异常（dispose 直接结束流）,
            //    这条路径走不到下面的 catch，必须在这里补一次收尾，
            //    否则用户点停止后 message 会一直停在 STREAMING
            if (handle[0].isCancelled()) {
                persistPartialOnAbort(prep, buffer);
            }
        } catch (BusinessException ex) {
            // 🔴 被中断导致的退出不能写 fail：abort() 已把 trace/message 落成 ABORTED，
            //    这里再写会覆盖成 FAILED，用户明明是自己停的，链路却记成故障
            if (handle[0].isCancelled()) {
                persistPartialOnAbort(prep, buffer);
                // 主动收尾：前端点停止后仍连着这条 SSE，不给结束信号会一直等到超时
                emitter.complete();
            } else if (outcome.claim()) {
                log.warn("[chat] 流式失败 code={} message={} traceId={}", ex.getCode(), ex.getMessage(),
                        prep.traceId());
                ssePublisher.sendError(emitter, ex.getCode(), ex.getMessage());
                chatService.fail(prep, buffer.toString(), ex.getCode(), ex.getMessage());
            }
        } catch (Exception ex) {
            if (handle[0].isCancelled()) {
                persistPartialOnAbort(prep, buffer);
                emitter.complete();
            } else if (outcome.claim()) {
                log.error("[chat] 流式异常 traceId={}", prep.traceId(), ex);
                ssePublisher.sendError(emitter, ErrorCode.INTERNAL_ERROR.getCode(),
                        ErrorCode.INTERNAL_ERROR.getMessage());
                chatService.fail(prep, buffer.toString(),
                        ErrorCode.INTERNAL_ERROR.getCode(), ex.getMessage());
            }
        } finally {
            // 幂等：emitter 已关闭时重复 complete() 安全
            emitter.complete();
        }
    }

    /**
     * 用户中断后，把已生成的部分落库。
     *
     * stop 线程只改状态、拿不到流线程的聚合缓冲，内容是空的。不管的话，
     * 用户点了停止再刷新，已看到的那半段回答就消失了。故由流线程收尾时补写一次。
     */
    private void persistPartialOnAbort(ChatPrepare prep, StringBuilder buffer) {
        String partial = buffer.toString();
        if (partial.isEmpty()) {
            log.info("[chat] 用户中断，尚无内容可落库 traceId={}", prep.traceId());
            return;
        }
        try {
            int n = messageService.abortAssistantByTraceId(prep.traceId(), partial);
            log.info("[chat] 用户中断，已保存部分内容 {} 字符 traceId={} 生效行数={}",
                    partial.length(), prep.traceId(), n);
        } catch (Exception ex) {
            // 🔴 部分内容写失败不能影响中断本身：用户要的是"停"，不是"存"
            log.warn("[chat] 保存部分内容失败（中断已生效）traceId={}", prep.traceId(), ex);
        }
    }

    /**
     * POST /api/conversations/chat/stop 中断。
     *
     * 必须带 traceId：一个会话可能有多条并发链路，只给 conversationId 无法确定停哪一条。
     */
    @Operation(summary = "中断流式对话",
            description = "停止指定 traceId 对应的链路。必须传 traceId 而非只用 conversationId——"
                    + "一个会话可能有多条并发链路，只给会话 id 无法确定停哪一条。\n\n"
                    + "服务端先写终态（ABORTED）再断流，顺序反了会把「用户主动停止」记成 FAILED。"
                    + "已结束的链路重复中断不报错（幂等返回成功）。不是自己的链路不会被打断。")
    @PostMapping("/chat/stop")
    public Result<Void> stop(@RequestBody @Valid StopChatRequestDTO dto) {
        Long userId = CurrentUserHolder.requireUserId();
        // abort 内部带 user_id 校验，不能只凭 traceId 让人中断他人链路
        boolean won = chatService.abort(dto.traceId(), dto.conversationId(), userId);
        if (won) {
            // 🔴 顺序不可反：先落终态再断流。
            //    反过来的话，流线程可能先收到取消异常、先把 fail() 写完，
            //    于是「用户主动停止」被记成 FAILED，而 abort 的条件更新因 status≠RUNNING 落空
            boolean broken = pythonAgentClient.cancelByTraceId(dto.traceId());
            log.info("[chat] 中断请求已受理 traceId={} 已断流={}", dto.traceId(), broken);
        }
        return Result.success(null);
    }

    /**
     * 取本轮上下文所需的历史消息；首轮无历史时返回空列表。
     *
     * @param turns          历史轮数，1 轮 = 一问一答 = 2 条消息（USER + ASSISTANT）
     * @param currentTraceId 本轮链路 id，用于精确排除本轮刚落库的两条占位消息
     */
    private java.util.List<AgentRuntimeContext.AgentMessage> historyOf(
            Long conversationId, int turns, String currentTraceId) {
        if (turns <= 0) {
            // 明确配置了「不带历史」
            return java.util.List.of();
        }

        // 一轮 = USER + ASSISTANT 两条
        int wanted = turns * 2;

        // 🔴 多查 2 条：本轮刚落库的两条占位也占 seq 名额。不多查的话
        // limit 会被它们占满，过滤本轮后历史不足 → 「配了 1 轮却一条历史都带不上」
        java.util.List<com.minicoze.server.conversation.entity.MessageEntity> rows =
                messageService.listRecentByConversation(conversationId, wanted + 2);

        // 🔴 判据必须是 traceId 精确相等。旧实现用 `!"USER".equals(role) || traceId == null`，
        // 对 USER 消息求值恒为 false（每条 USER 都带 traceId）→ 历史里的 USER 消息
        // 被全部过滤，模型看不到用户问过什么，即「多轮记不住」的根因。
        java.util.List<com.minicoze.server.conversation.entity.MessageEntity> historyRows =
                new java.util.ArrayList<>(rows.size());
        for (com.minicoze.server.conversation.entity.MessageEntity m : rows) {
            if (currentTraceId != null && currentTraceId.equals(m.getTraceId())) {
                continue;
            }
            historyRows.add(m);
        }

        // 过滤后再按「最近 N 条」截断，保证配了几轮就带几轮
        if (historyRows.size() > wanted) {
            historyRows = historyRows.subList(historyRows.size() - wanted, historyRows.size());
        }

        java.util.List<AgentRuntimeContext.AgentMessage> messages = new java.util.ArrayList<>(historyRows.size());
        for (com.minicoze.server.conversation.entity.MessageEntity m : historyRows) {
            messages.add(new AgentRuntimeContext.AgentMessage(m.getRole(), m.getContent(), null));
        }
        return messages;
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
     * 兼容布尔 true 与字符串 "true" 两种形态——反序列化到
     * {@code Map<String,Object>} 时值类型取决于上游怎么写。
     */
    private boolean isReasoning(Map<String, Object> data) {
        if (data == null) {
            return false;
        }
        Object v = data.get("reasoning");
        return Boolean.TRUE.equals(v) || "true".equals(String.valueOf(v));
    }
}
