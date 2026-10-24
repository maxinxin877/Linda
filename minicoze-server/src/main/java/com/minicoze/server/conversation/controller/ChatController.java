package com.minicoze.server.conversation.controller;

import java.util.Map;
import java.util.concurrent.Executor;

import com.minicoze.server.security.TraceIdContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.constant.SseEventType;
import com.minicoze.server.common.Result;
import com.minicoze.server.common.constant.TraceConstants;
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
import com.minicoze.server.security.CurrentUserHolder;

import jakarta.validation.Valid;

 /**
 * 流式对话入口（SSE）。
 *
 * 🔴 链路 A 用 SSE（浏览器↔Java）。前端用 fetch + ReadableStream 读，
 * 不用 EventSource——后者只支持 GET，无法携带请求体。
 *
 * ⚠️ context-path 陷阱：本类 @RequestMapping("/conversations")，
 * 对外实际路径是 POST /api/conversations/chat。绝不能再写 /api 前缀，
 * 写了就是 /api/api/conversations。
 */
@RestController
@RequestMapping("/conversations")
public class ChatController {

    private static final Logger log = LoggerFactory.getLogger(ChatController.class);

    /** SseEmitter 超时：与 Python 侧 timeoutSeconds（300s）对齐 */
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
        // 🔴 必须注入 traceExecutor：默认线程池不经过 TaskDecorator，异步线程会丢 traceId
        this.traceExecutor = traceExecutor;
    }

     /**
     * POST /api/conversations/chat 流式对话（唯一入口）。
     *
     * 🔴 准备阶段必须同步执行：三张表落库完成才能拿到 conversationId 下发
     * start 帧；若放到异步线程里，前端会先收到一个空的连接再等 id。
     * 主键冲突（重复 traceId）在这一步抛 40901。
     */
    @PostMapping("/chat")
    public SseEmitter chat(@RequestBody @Valid ChatRequestDTO req,
                           @RequestHeader(value = TraceConstants.HEADER, required = false) String rawTraceId) {
        Long userId = CurrentUserHolder.requireUserId();
        // traceId 已在 TraceIdFilter 解析校验过并写入上下文，这里直接取
        String traceId = TraceIdContext.get();

        SseEmitter emitter = new SseEmitter(SSE_TIMEOUT_MS);

        // 铁律①：准备阶段（事务内），失败直接抛→ GlobalExceptionHandler 转业务码
        ChatPrepare prep = chatService.prepare(req, traceId, userId);

        // start 帧：conversationId 在此首次下发
        ssePublisher.sendStart(emitter, prep.conversationId(), prep.userMessageId(),
                prep.assistantMessageId(), prep.assistantSeq(), prep.traceId());

        // 🔴 铁律②：流式期间【绝不开事务】。整段在异步线程里做 token 内存聚合
        traceExecutor.execute(() -> streamTo(emitter, prep, req));

        return emitter;
    }

    /** 流式主循环：在异步线程里执行，不占用请求线程 */
    private void streamTo(SseEmitter emitter, ChatPrepare prep, ChatRequestDTO req) {
        // 🔴 内存聚合，绝不逐帧落库——逐 token 写库会把一次流式变成上千次写操作
        StringBuilder buffer = new StringBuilder();
        AgentRunSummary[] summary = {AgentRunSummary.empty()};

        try {
            // 🔴 数决定了历史轮数必须先取：轮要查多少条历史消息，
            //    顺序上「取轮数」在「查历史」之前。
            //    轮数来自 agent_version.history_turns（核心 A 的字段）。
            int historyTurns = agentConfigService.historyTurns(prep.agentId(), req.isPreviewFlag());

            AgentRuntimeContext ctx = agentConfigService.buildContext(
                    prep.agentId(), req.isPreviewFlag(),
                    historyOf(prep.conversationId(), historyTurns, prep.traceId()),
                    prep.firstUserText(),
                    req.variables(),
                    // 🔴 透传给 Python 供知识库检索写 retrieve_trace.conversation_id
                    //    （RAG §2.12 双通道：头走 trace_id，body 走 conversation_id）
                    //    直接传 Long 不转字符串：这是服务端到服务端的内部契约，
                    //    不过浏览器、不存在 JS 精度问题；转字符串反而让 Python 多一次
                    //    字符串→数字解析，对面若用 @NotBlank 校验还会直接 400。
                    prep.conversationId());

            AgentRunRequestDTO runReq = new AgentRunRequestDTO(ctx, null, null);

            pythonAgentClient.run(runReq, event -> {
                switch (event.type()) {
                    case SseEventType.TOKEN -> {
                        String text = str(event.data(), "text");
                        boolean reasoning = isReasoning(event.data());
                        // 🔴 reasoning=true 是推理模型的**思考过程**（思维链），
                        //    不是正文：推给前端显示，但**绝不累加进 buffer**——
                        //    否则思维链会混进 message.content 落库，
                        //    用户刷新后看到的是「思考过程 + 答案」的拼接体。
                        //    7 类事件是冻结契约，思维链不新增第 8 类事件，
                        //    靠这个标记位区分。
                        if (!reasoning) {
                            buffer.append(text);
                        }
                        ssePublisher.sendToken(emitter, text, reasoning);
                    }
                    case SseEventType.TOOL_CALL -> ssePublisher.sendToolCall(emitter, event.data());
                    // 🔴 工具事件必须【先落对方表、再推 SSE】（由核心 F/C 实现），
                    //    此处只转发不落库
                    case SseEventType.TOOL_RESULT -> ssePublisher.sendToolResult(emitter, event.data());
                    case SseEventType.REFERENCE -> ssePublisher.sendReference(emitter, event.data());
                    case SseEventType.DONE -> {
                        summary[0] = AgentRunSummary.from(event.data());
                        ssePublisher.sendDone(emitter, event.data());
                        // 铁律②：终态单事务
                        chatService.finish(prep, buffer.toString(), summary[0]);
                    }
                    case SseEventType.ERROR -> {
                        ssePublisher.sendError(emitter, ErrorCode.UPSTREAM_ERROR.getCode(),
                                str(event.data(), "message"));
                        chatService.fail(prep, buffer.toString(),
                                ErrorCode.UPSTREAM_ERROR.getCode(),
                                str(event.data(), "message"));
                    }
                    default -> log.debug("[chat] 忽略未知事件类型 type={}", event.type());
                }
            });
        } catch (BusinessException ex) {
            log.warn("[chat] 流式失败 code={} message={} traceId={}", ex.getCode(), ex.getMessage(),
                    prep.traceId());
            ssePublisher.sendError(emitter, ex.getCode(), ex.getMessage());
            chatService.fail(prep, buffer.toString(), ex.getCode(), ex.getMessage());
        } catch (Exception ex) {
            log.error("[chat] 流式异常 traceId={}", prep.traceId(), ex);
            ssePublisher.sendError(emitter, ErrorCode.INTERNAL_ERROR.getCode(),
                    ErrorCode.INTERNAL_ERROR.getMessage());
            chatService.fail(prep, buffer.toString(),
                    ErrorCode.INTERNAL_ERROR.getCode(), ex.getMessage());
        } finally {
            emitter.complete();
        }
    }

     /**
     * POST /api/conversations/chat/stop 中断。
     *
     * 🔴 必须带 traceId：一个会话可能有多条并发链路，只给 conversationId
     * 无法确定停哪一条。
     */
    @PostMapping("/chat/stop")
    public Result<Void> stop(@RequestBody @Valid StopChatRequestDTO dto) {
        Long userId = CurrentUserHolder.requireUserId();
        // 🔴 abort 内部带 user_id 校验，不能只凭 traceId 让任何人中断他人的链路
        boolean won = chatService.abort(dto.traceId(), dto.conversationId(), userId);
        return Result.success(null);
    }

    /**
     * 取历史消息（供本轮上下文用）；首轮对话无历史，返回空列表。
     *
     * 🔴 <b>轮数由 Agent 版本配置决定</b>（{@code agent_version.history_turns}，
     * 核心 A 的字段，经 {@link AgentConfigService#historyTurns} 取）。
     *
     * @param conversationId 会话 id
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

        // 🔴 多查 2 条：本轮刚落库的占位消息（user + assistant）也占 seq 名额，
        //    不多查的话 limit 会被它们占满 → 过滤掉本轮后历史条数不足，
        //    表现为「配了 1 轮却一条历史都带不上」。
        java.util.List<com.minicoze.server.conversation.entity.MessageEntity> rows =
                messageService.listRecentByConversation(conversationId, wanted + 2);

        // 🔴 先过滤掉本轮刚落库的两条占位消息（user + assistant 占位）。
        //    判据是 traceId 精确相等。
        //
        //    ⚠️ 旧实现是 `!"USER".equals(role) || traceId == null`——
        //    对 USER 消息求值 = `false || (traceId == null)`，而每条 USER 消息
        //    都带 traceId（prepare 阶段必设）→ **历史里的 USER 消息被全过滤掉**，
        //    模型只看到 assistant 的回答，看不到用户问过什么。
        //    这就是「多轮对话记不住用户问过啥」的根因。
        java.util.List<com.minicoze.server.conversation.entity.MessageEntity> historyRows =
                new java.util.ArrayList<>(rows.size());
        for (com.minicoze.server.conversation.entity.MessageEntity m : rows) {
            if (currentTraceId != null && currentTraceId.equals(m.getTraceId())) {
                continue;
            }
            historyRows.add(m);
        }

        // 过滤后仍按「最近 N 条」取，保证配了几轮就带几轮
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
     * 该 token 帧是不是推理模型的思考过程。
     *
     * <p>Python 侧在 {@code reasoning_content} 上打这个标记（见 runtime.py）。
     * 兼容两种形态：布尔 true 与字符串 "true"——JSON 反序列化到
     * {@code Map<String,Object>} 时值类型取决于上游怎么写的。
     */
    private boolean isReasoning(Map<String, Object> data) {
        if (data == null) {
            return false;
        }
        Object v = data.get("reasoning");
        return Boolean.TRUE.equals(v) || "true".equals(String.valueOf(v));
    }
}
