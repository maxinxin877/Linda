package com.minicoze.server.conversation.controller;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;

import com.minicoze.server.config.TraceExecutorConfig;
import com.minicoze.server.security.TraceIdContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import com.minicoze.server.common.Result;
import com.minicoze.server.common.model.AgentRuntimeContext;
import com.minicoze.server.common.model.agent.AgentMetaBundle;
import com.minicoze.server.conversation.service.AgentConfigService;
import com.minicoze.server.conversation.service.AgentRunSummary;
import com.minicoze.server.conversation.service.AttachmentDocumentService;
import com.minicoze.server.conversation.service.AttachmentVisionService;
import com.minicoze.server.conversation.service.ChatPrepare;
import com.minicoze.server.conversation.service.ChatService;
import com.minicoze.server.conversation.service.MessageService;
import com.minicoze.server.conversation.service.PythonAgentClientService;
import com.minicoze.server.conversation.service.SseEventPublisher;
import com.minicoze.server.conversation.service.TokenEstimator;
import com.minicoze.server.conversation.mapper.ConversationMapper;
import com.minicoze.server.conversation.stream.ChatStreamRunner;
import com.minicoze.server.conversation.stream.ContextCompressionService;
import com.minicoze.server.conversation.stream.StreamTerminalPort;
import com.minicoze.server.conversation.dto.ChatRequestDTO;
import com.minicoze.server.conversation.dto.StopChatRequestDTO;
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
 *
 * 流的执行（回调注册、事件分发、终态降级、断流）全部交给
 * {@link ChatStreamRunner}，与外部 SDK 入口共用同一份实现。本类只保留
 * 浏览器入口独有的东西：历史消息从库里查、终态写 message + trace。
 */
@Tag(name = "对话-流式对话", description = "发起 SSE 流式对话与中断。浏览器侧需用 fetch + ReadableStream 读取")
@RestController
@RequestMapping("/conversations")
public class ChatController {

    private static final Logger log = LoggerFactory.getLogger(ChatController.class);

    /**
     * 历史消息总字符预算（兜底闸）。
     *
     * {@code MAX_HISTORY_TURNS}(100) 只限制条数（200 条），字符数仍然无界：
     * {@code message.content} 是 TEXT，模型输出可达 {@code maxTokens=8192} 对应的数万字符，
     * 200 条 × 数万 ≈ 千万字符，足以撑爆内存并让上游 400（超出上下文窗口）。
     *
     * 取 20 万字符约 10 万 token 量级，已高于绝大多数模型的上下文窗口，
     * 正常流量触不到；它拦的是「长文档问答把整篇塞进历史」这类失控。
     */
    private static final int HISTORY_MAX_CHARS = 200_000;

    /** 历史过滤/截断用的 role 字面量（DB 里是大写） */
    private static final String ROLE_USER = "USER";

    private final ChatService chatService;
    private final MessageService messageService;
    private final AgentConfigService agentConfigService;
    private final PythonAgentClientService pythonAgentClient;

    /**
     * 入口无关的流执行器。
     *
     * 构造时已注入 {@code streamExecutor}。必须用 {@code streamExecutor}
     * 而不是 {@code traceExecutor}：{@code streamTo} 一直占着线程直到整条流结束
     * （最长 305s），而 {@code traceExecutor} 承载的是三路工具元数据、核心 A 绑定查询
     * 这类带 500ms 硬超时的短任务。两者混在一个池里，4 条并发流就能把短任务
     * 全部挤到超时，工具与知识库静默降级。详见 {@link TraceExecutorConfig} 的类注释。
     */
    private final ChatStreamRunner runner;

    /** 摘要读写。只在流式线程里用，不参与 prepare 的行锁区间 */
    private final ConversationMapper conversationMapper;

    /** 上下文压缩。失败自动降级为原截断路径，不影响对话 */
    private final ContextCompressionService compressionService;

    /** 图片转文字：主模型多数不吃图，Agent 可单独绑视觉模型 */
    private final AttachmentVisionService attachmentVisionService;

    /** 文档解析：把上传的 pdf/docx/xlsx 等提取成文字进上下文 */
    private final AttachmentDocumentService attachmentDocumentService;

    public ChatController(ChatService chatService,
                          MessageService messageService,
                          AgentConfigService agentConfigService,
                          PythonAgentClientService pythonAgentClient,
                          SseEventPublisher ssePublisher,
                          ConversationMapper conversationMapper,
                          ContextCompressionService compressionService,
                          AttachmentVisionService attachmentVisionService,
                          AttachmentDocumentService attachmentDocumentService,
                          @Qualifier(TraceExecutorConfig.STREAM_EXECUTOR_NAME) Executor streamExecutor) {
        this.chatService = chatService;
        this.messageService = messageService;
        this.agentConfigService = agentConfigService;
        this.pythonAgentClient = pythonAgentClient;
        this.conversationMapper = conversationMapper;
        this.compressionService = compressionService;
        this.attachmentVisionService = attachmentVisionService;
        this.attachmentDocumentService = attachmentDocumentService;
        this.runner = new ChatStreamRunner(pythonAgentClient, ssePublisher, streamExecutor);
    }

    /**
     * POST /api/conversations/chat 流式对话（唯一入口）。
     *
     * 准备阶段必须同步执行：三张表落库完成后才能下发 start 帧，
     * 放到异步线程里前端会先拿到空连接再等 id。重复 traceId 在此抛 40901。
     *
     * 本方法不接收 {@code X-Trace-Id} 形参：请求头由 {@code TraceIdFilter}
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
                    后续必须带上。重复 traceId 返回 40901，会话不存在或无权返回 40400，
                    流式并发已达上限返回 42900。""")
    @PostMapping("/chat")
    public SseEmitter chat(@RequestBody @Valid ChatRequestDTO req) {
        Long userId = CurrentUserHolder.requireUserId();
        // traceId 已由 TraceIdFilter 解析并写入上下文
        String traceId = TraceIdContext.get();

        // 准备阶段（事务内），失败直接抛，由 GlobalExceptionHandler 转业务码
        ChatPrepare prep = chatService.prepare(req, traceId, userId);

        // port 必须先在闭包外构造：ContextBuilder 里要把压缩耗时记到它上面，
        // 而 ContextBuilder 又作为参数传给 runner.start —— 两者是同一轮的两个视角
        ChatTerminalPort port = new ChatTerminalPort(prep);

        // 上下文组装放在 ContextBuilder 里（异步线程执行）：它要查历史消息，
        // 放在请求线程会让「prepare 之后、返回 emitter 之前」多出一次数据库往返。
        return runner.start(
                "chat",
                // start 帧：conversationId 在此首次下发
                new ChatStreamRunner.StartFrame(prep.conversationId(), prep.userMessageId(),
                        prep.assistantMessageId(), prep.assistantSeq()),
                () -> buildRuntimeContext(prep, req, port),
                port,
                // Agent 级轮数上限：缺了这行，配置页设的值永远送不到 Python，
                // 表现为「设了 10 轮实际还是 3 轮」。曾被合并冲突误删过。
                prep.agentInfo() == null ? null : prep.agentInfo().toolCallLimit());
    }

    /**
     * 本轮文档注入预算。
     *
     * 历史已经很长时归零：文档正文不进 message.content，压缩服务看不见它，
     * 所以它是纯「叠加」的。历史 6000 token 再叠 6000 文档会远超模型窗口。
     */
    private int documentBudget(List<AgentRuntimeContext.AgentMessage> history) {
        if (history == null || history.isEmpty()) {
            return AttachmentDocumentService.INJECT_TOKEN_BUDGET;
        }
        int historyTokens = TokenEstimator.estimateMessages(
                history.stream().map(AgentRuntimeContext.AgentMessage::content).toList());
        if (historyTokens > AttachmentDocumentService.HISTORY_GUARD_TOKENS) {
            return 0;
        }
        return AttachmentDocumentService.INJECT_TOKEN_BUDGET;
    }

    /** 组装 Python 侧上下文。在主循环线程执行（含查历史）。 */
    private AgentRuntimeContext buildRuntimeContext(ChatPrepare prep, ChatRequestDTO req,
                                                    ChatTerminalPort port) {
        // 先取轮数再查历史（顺序不可换）。轮数来自 prepare 阶段查好的
        // agent_version.history_turns，此处不回查核心 A。
        int historyTurns = agentConfigService.historyTurns(prep.agentInfo());
        List<AgentRuntimeContext.AgentMessage> history =
                historyOf(prep.conversationId(), historyTurns, prep.traceId());

        // 上下文压缩：超过 token 阈值时把早期消息压成摘要，避免长对话把
        // 用户早先交代的关键约束静默丢弃。失败一律降级（见 ContextCompressionService），
        // 不会影响本轮对话。
        history = compressIfNeeded(prep, history, port);

        // 图片转文字：必须在**这里**做，而不是 prepare。
        // 视觉是外部 HTTP（数百毫秒到数秒），prepare 全程持会话行锁，
        // 放进去会让同一会话的并发请求排队等到超时。
        // 本方法跑在流式线程里，等网络不占锁。
        String userContent = prep.userContent();

        // 文档解析：同样在这里做（解析 50 页 PDF 约 1~2 秒，不能占锁）。
        // 顺序放在视觉之前：文档是文字主体，图片描述是补充，
        // 模型先读到正文再读到转述，理解成本更低。
        int docBudget = documentBudget(history);
        String documentText = attachmentDocumentService.describeDocuments(
                prep.userMessageId(), prep.userId(), prep.traceId(), docBudget);
        if (documentText != null && !documentText.isEmpty()) {
            userContent = userContent + documentText;
        }

        // 图片不再预转述，改为按需工具（vision__describe_image）。
        //
        // 为什么改：预转述是「不管用户问不问，先花一次视觉调用写段通用描述」。
        // 三个问题 —— 用户没问图时白花钱、问具体细节答不准（通用描述里没那个数）、
        // 两次有损压缩（视觉模型写一遍、主模型再读一遍）。
        // 改成工具后，模型只在真需要看图时才调用，并且带着具体问题去问。
        //
        // 注入判定必须在 buildContext 之前做：判定为真时还要往本轮文本里
        // 追加一句提示，而那句提示是 content 的一部分。
        boolean exposeVision = shouldExposeVisionTool(prep);
        if (exposeVision) {
            // 只在**本轮给模型看的文本**里加，不写 message.content：
            // 历史里用户看到的仍应是自己写的原文。
            userContent = userContent + visionReminder();
        }

        AgentRuntimeContext context = agentConfigService.buildContext(
                prep.agentInfo(),
                history,
                // 用 userContent 不用 firstUserText：后者只有 30 字（标题素材），
                // 当输入传给模型会静默截断超长提问
                userContent,
                req.variables(),
                // 透传给 Python 供知识库检索写 retrieve_trace.conversation_id
                // （RAG §2.12 双通道：头走 trace_id，body 走 conversation_id）。
                // 保持 Long 不转字符串：服务端间内部契约，不过浏览器、无 JS 精度问题。
                prep.conversationId(),
                // 本轮 user 消息 id：Python 只做透传，工具调用回填
                // plugin_invocation / workflow_run 的 message_id。落库归核心 F/C。
                // 用 user 不用 assistant：工具流水要回答「哪一轮提问触发了它」，
                // assistant 占位 id 只在流末 UPDATE 和 start 帧里有意义。
                prep.userMessageId(),
                // agentId 必传：Python 拿它当工具调用的归属列
                // （plugin_invocation.agent_id NOT NULL），缺了插件/工作流 100% 失败
                prep.agentId());

        return maybeExposeVisionTool(context, prep);
    }

    /**
     * 本轮是否该给模型暴露视觉工具。
     *
     * 三个条件缺一不可，否则每个纯文字对话都会多一个用不上的工具：
     * 污染提示词、增加模型误调概率，还白算一遍 token。
     */
    private boolean shouldExposeVisionTool(ChatPrepare prep) {
        Long visionConfigId = prep.agentInfo() == null
                ? null : prep.agentInfo().visionConfigIdAsLong();
        if (visionConfigId == null) {
            log.info("[vision] 不注入视觉工具：Agent 未配置视觉模型 traceId={}", prep.traceId());
            return false;
        }
        int imageCount = attachmentVisionService.countImages(prep.userMessageId());
        if (imageCount == 0) {
            log.info("[vision] 不注入视觉工具：本轮没有图片附件 messageId={} traceId={}",
                    prep.userMessageId(), prep.traceId());
            return false;
        }
        log.info("[vision] 判定需要视觉工具 图片数={} messageId={} traceId={}",
                imageCount, prep.userMessageId(), prep.traceId());
        return true;
    }

    /**
     * 贴近本轮问题的一句提醒。
     *
     * 为什么不能只靠 system prompt：实测同一张图、同一个问题，
     * 系统提示里的说明有时会被模型完全忽略（它直接答「你没传图」）。
     * 把提醒挂在用户问题后面，按 recency 才稳得住。
     *
     * 这段只进发给模型的 content，不写库 —— 用户历史里看到的仍是原文。
     */
    private String visionReminder() {
        return "\n\n[系统提示] 本轮用户上传了图片，图片内容没有随消息附上。"
                + "回答任何与图片有关的问题前，必须先调用 "
                + VISION_TOOL_NAME + "，并把用户的问题作为 question 传入；"
                + "不要声称「没有收到图片」或凭猜测作答。";
    }

    /**
     * 本轮有图片、且 Agent 配了视觉模型时，把视觉工具注入给模型。
     *
     * 三个条件缺一不可，否则每个纯文字对话都会多一个用不上的工具：
     * 污染提示词、增加模型误调概率，还白算一遍 token。
     *
     * 工具定义在这里下发而不是让用户去插件市场绑定：图片理解是平台基础能力，
     * 不该要求每个使用者先绑一个插件。
     */
    private AgentRuntimeContext maybeExposeVisionTool(AgentRuntimeContext context, ChatPrepare prep) {
        if (!shouldExposeVisionTool(prep)) {
            return context;
        }

        List<AgentRuntimeContext.AgentTool> tools = new ArrayList<>(context.tools());
        tools.add(new AgentRuntimeContext.AgentTool(
                VISION_TOOL_NAME,
                "当用户的问题需要依据本轮上传的图片内容才能回答时调用。"
                        + "把问题写成具体的问法（例如「第三行的金额是多少」），"
                        + "不要只写「描述一下图片」。图片里没有相关信息时它会如实说明。",
                VISION_TOOL_PARAMETERS,
                // refId / pluginCode 留空：这个工具由 Python 内部的视觉分支直接执行，
                // 不走核心 F 的 plugin_invoke 通道
                null, null));
        log.info("[vision] 已注入视觉工具 工具总数={} messageId={} traceId={}",
                tools.size(), prep.userMessageId(), prep.traceId());
        return new AgentRuntimeContext(context.agentConfig(), context.messages(), tools,
                context.variables(), context.conversationId(), context.traceId(),
                context.userMessageId());
    }

    /** 视觉工具的完整名：plugin.code + __ + tool.code 的形态，与既有工具保持一致 */
    private static final String VISION_TOOL_NAME = "vision__describe_image";

    private static final Map<String, Object> VISION_TOOL_PARAMETERS = Map.of(
            "type", "object",
            "properties", Map.of(
                    "question", Map.of(
                            "type", "string",
                            "description", "针对图片的具体问题"),
                    "image_index", Map.of(
                            "type", "integer",
                            "description", "第几张图，从 1 开始；省略表示全部",
                            "minimum", 1)),
            "required", List.of("question"));

    /**
     * 按需压缩历史消息。
     *
     * 任何失败都返回原列表——压缩是优化，不能因为模型调不通就让对话挂掉。
     *
     * 压缩成功后立刻回写 conversation。回写失败只记日志不影响本轮：
     * 摘要这次已经在内存里生效了，最坏情况是下一轮重新压一次。
     */
    private List<AgentRuntimeContext.AgentMessage> compressIfNeeded(
            ChatPrepare prep, List<AgentRuntimeContext.AgentMessage> history,
            ChatTerminalPort port) {
        if (history == null || history.isEmpty()) {
            return history;
        }

        // 只测 compressIfNeeded 的整段（含查摘要 + 模型调用），不含历史查询。
        // 单独测 maybeCompress 会漏掉 selectSummary 这次 IO，
        // 而这一路同样是首字之前的阻塞。
        long compressStartNanos = System.nanoTime();
        try {
            List<String> contents = new ArrayList<>(history.size());
            for (AgentRuntimeContext.AgentMessage m : history) {
                contents.add(m.content());
            }

            // 已有摘要就不再压（避免摘要逐版本漂移），由 Service 内部判断
            String existing = null;
            if (prep.conversationId() != null) {
                var summaryRow = conversationMapper.selectSummary(prep.conversationId());
                if (summaryRow != null) {
                    existing = summaryRow.summary();
                }
            }

            // 必须用 build(bundle) 而不是 buildForTrace：后者刻意**不解密**
            // 模型凭据（它是给持行锁的 prepare 用的），baseUrl/apiKey 都会是 null，
            // 压缩调用必然降级。这里传空 bundle 是有意的——压缩只需要模型凭据，
            // 不需要插件/工作流/知识库那三路元数据，传空可避免多一轮并行查询。
            AgentRuntimeContext.AgentConfig config = agentConfigService.build(
                    prep.agentInfo(), AgentMetaBundle.empty(), prep.agentId());

            var result = compressionService.maybeCompress(contents, existing, config, prep.traceId());
            if (!result.compressed()) {
                return history;
            }
            // 拼成：system(摘要) + 保留的最近若干条原文
            List<AgentRuntimeContext.AgentMessage> merged = new ArrayList<>();
            merged.add(new AgentRuntimeContext.AgentMessage(
                    "SYSTEM",
                    "[以下是本次会话早期内容的摘要]\n" + result.summary(),
                    null));
            merged.addAll(history.subList(result.keepFrom(), history.size()));

            writeSummarySafely(prep, result);
            return merged;
        } catch (Exception ex) {
            log.warn("[chat] 上下文压缩异常，本轮使用原始历史 traceId={} reason={}",
                    prep.traceId(), ex.toString());
            return history;
        } finally {
            // 🔴 必须放 finally：压缩抛异常时同样阻塞过首字，
            //    只记成功路径会让「压缩失败但拖慢首字」这种情况完全不可见。
            port.recordCompressCost(System.nanoTime() - compressStartNanos);
        }
    }

    /**
     * 回写摘要，失败只记日志。
     *
     * {@code summaryUntilSeq} 取「已压缩的最后一条消息的 seq」。
     * 这里没有逐条 seq，用本轮 user 消息的 seq 兜底并留出余量——
     * 目的是给下一轮一个稳定边界，不要求精确到每一条。
     */
    private void writeSummarySafely(ChatPrepare prep, ContextCompressionService.Result result) {
        try {
            // ChatPrepare.assistantSeq 是 int 基本类型，不会是 null。
            // 这里用它当摘要边界：它是本轮 assistant 占位消息的 seq，
            // 即「已产出内容的最新位置」，下一轮据此知道摘要覆盖到哪。
            int untilSeq = prep.assistantSeq();
            if (untilSeq <= 0) {
                return;
            }
            int written = conversationMapper.writeSummary(
                    prep.conversationId(), result.summary(), untilSeq, LocalDateTime.now());
            log.info("[chat] 上下文摘要已落库 traceId={} untilSeq={} 影响行数={}",
                    prep.traceId(), untilSeq, written);
        } catch (Exception ex) {
            log.warn("[chat] 摘要落库失败（本轮摘要已在内存生效）traceId={} reason={}",
                    prep.traceId(), ex.toString());
        }
    }

    /**
     * 浏览器入口的终态写入：message + trace 两张表。
     *
     * 与外部 SDK 入口的唯一差别就在这类里（那边只有 agent_trace）。
     * 适配成 {@link StreamTerminalPort} 后，执行器不必知道有这个差别。
     */
    private final class ChatTerminalPort implements StreamTerminalPort {

        private final ChatPrepare prep;

        /**
         * 本轮上下文压缩耗时（毫秒）。
         *
         * 为什么放在这里而不是 ChatPrepare：压缩发生在流式线程的 context.build() 里，
         * 那时 prep 早已构造完毕（它是不可变 record）。本类是每轮新建的，
         * 正好承载「本轮运行期才知道」的数据。
         *
         * -1 表示本轮未触发压缩（默认值），落库时写 0；
         * 与「未测量」区分开——后者是历史数据的 null。
         */
        private int compressCostMs = -1;

        private ChatTerminalPort(ChatPrepare prep) {
            this.prep = prep;
        }

        /** 记录本轮压缩耗时。由 compressIfNeeded 在真的调用了压缩后调用。 */
        void recordCompressCost(long nanos) {
            this.compressCostMs = (int) java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(nanos);
        }

        private Integer compressCostForTrace() {
            // 未触发压缩 → 0（明确「没花钱」）；触发过 → 实际耗时。
            // 不返回 null：null 的含义是「没测过」，与「没压缩」不是一回事
            return compressCostMs < 0 ? 0 : compressCostMs;
        }

        @Override
        public String traceId() {
            return prep.traceId();
        }

        @Override
        public boolean success(String content, AgentRunSummary summary) {
            chatService.finish(prep, content, summary, compressCostForTrace());
            return true;
        }

        @Override
        public boolean fail(Integer code, String message) {
            try {
                // 浏览器入口的 fail 需要 partialText 形参：终态失败时正文按空落，
                // 已产出的部分由 persistPartial 单独补写，二者职责不同
                chatService.fail(prep, "", code, message);
                return true;
            } catch (Exception ex) {
                // 连降级终态都写不进去（多半是连接池耗尽）。此时 message 停在 STREAMING、
                // trace 停在 RUNNING，且没有任何定时任务清理——这条日志是人工修数据的
                // 唯一线索，所以写全 traceId。执行器还会再记一条，两处都有必要：
                // 这里能带上 prep 上的会话信息。
                log.error("[chat] 终态写入失败，message/trace 将永久悬挂，需人工修复 traceId={}",
                        prep.traceId(), ex);
                return false;
            }
        }

        @Override
        public void timeout(String partialText) {
            chatService.timeout(prep, partialText == null ? "" : partialText);
        }

        @Override
        public boolean abort() {
            return chatService.abort(prep.traceId(), prep.conversationId(), prep.userId());
        }

        @Override
        public void persistPartial(String partialText) {
            int n = messageService.abortAssistantByTraceId(prep.traceId(), partialText);
            log.info("[chat] 用户中断，已保存部分内容 traceId={} 生效行数={}", prep.traceId(), n);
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
            // 顺序不可反：先落终态再断流。
            // 反过来的话，流线程可能先收到取消异常、先把 fail() 写完，
            // 于是「用户主动停止」被记成 FAILED，而 abort 的条件更新因 status≠RUNNING 落空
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

        // 多查 2 条：本轮刚落库的两条占位也占 seq 名额。不多查的话
        // limit 会被它们占满，过滤本轮后历史不足 → 「配了 1 轮却一条历史都带不上」
        java.util.List<com.minicoze.server.conversation.entity.MessageEntity> rows =
                messageService.listRecentByConversation(conversationId, wanted + 2);

        // 判据必须是 traceId 精确相等。旧实现用 `!"USER".equals(role) || traceId == null`，
        // 对 USER 消息求值恒为 false（每条 USER 都带 traceId）→ 历史里的 USER 消息
        // 被全部过滤，模型看不到用户问过什么，即「多轮记不住」的根因。
        java.util.List<com.minicoze.server.conversation.entity.MessageEntity> historyRows =
                new java.util.ArrayList<>(rows.size());
        for (com.minicoze.server.conversation.entity.MessageEntity m : rows) {
            if (currentTraceId != null && currentTraceId.equals(m.getTraceId())) {
                continue;
            }
            // 空内容不进上下文。上一轮「还没出 token 就点停止」或「Python 直接报错」
            // 都会留下 content='' 的 assistant 行；而 Python 侧明确要求保留
            // 空 assistant（runtime.py: `if not content and msg.role != "ASSISTANT": continue`），
            // 也就是这条空消息会真的发给模型——浪费 token 还让模型困惑。
            // 外部链路的 normalize() 早就有这层过滤，主链路此前漏了，两条链路行为不对称。
            if (m.getContent() == null || m.getContent().isBlank()) {
                continue;
            }
            historyRows.add(m);
        }

        // 过滤后再按「最近 N 条」截断，保证配了几轮就带几轮
        if (historyRows.size() > wanted) {
            historyRows = historyRows.subList(historyRows.size() - wanted, historyRows.size());
        }

        // 再按字符预算兜一道：条数有界不等于体量有界（见 HISTORY_MAX_CHARS）
        historyRows = trimByChars(historyRows);

        java.util.List<AgentRuntimeContext.AgentMessage> messages =
                new java.util.ArrayList<>(historyRows.size());
        for (com.minicoze.server.conversation.entity.MessageEntity m : historyRows) {
            // role 只做兜底（DB 里恒非空且有 CHECK 约束），不改语义
            messages.add(new AgentRuntimeContext.AgentMessage(
                    m.getRole() == null ? ROLE_USER : m.getRole(), m.getContent(), null));
        }
        return messages;
    }

    /**
     * 按总字符预算从「最近」往回保留，并把起点对齐到 user。
     *
     * 为什么截断点必须落在 user：history 是「user 问 / assistant 答」交替的序列，
     * 从中间切会让模型收到一段没有提问的「助手自说自话」，语义错乱且部分端点直接 400。
     * 与 {@code ApiChatServiceImpl#trimHistory} 同一判据，只是那边按条数、这边按字符。
     *
     * @return 原列表或其子视图；至少保留最后一条（哪怕它单独就超预算）
     */
    private java.util.List<com.minicoze.server.conversation.entity.MessageEntity> trimByChars(
            java.util.List<com.minicoze.server.conversation.entity.MessageEntity> rows) {
        int total = 0;
        int start = rows.size();
        for (int i = rows.size() - 1; i >= 0; i--) {
            int len = rows.get(i).getContent() == null ? 0 : rows.get(i).getContent().length();
            // 至少留一条：单条就超预算时不能返回空历史，否则「有历史却不带」更难排查
            if (total + len > HISTORY_MAX_CHARS && start < rows.size()) {
                break;
            }
            total += len;
            start = i;
        }

        // 起点落在 assistant 上时，这一轮缺提问。优先向后让位到最近的 user
        // （整轮丢掉：宁可不带，也不给模型一段没有提问的「助手自说自话」）。
        if (start < rows.size() && !ROLE_USER.equalsIgnoreCase(rows.get(start).getRole())) {
            int forward = start;
            while (forward < rows.size() && !ROLE_USER.equalsIgnoreCase(rows.get(forward).getRole())) {
                forward++;
            }
            if (forward < rows.size()) {
                start = forward;
            } else {
                // 向后已经没有 user 了——说明预算内只剩「最后一轮的 assistant」。
                // 此时必须向前把这一轮的提问补进来，而不是返回空历史。
                // 真实场景：一条 30 万字的超长提问 + 短回答，从后往前累加时
                // 提问超预算被 break、起点停在 assistant，向后找不到 user，
                // 于是「至少留一条」的保护形同虚设，最终返回空——恰恰是上面注释禁止的结果。
                int backward = start;
                while (backward >= 0 && !ROLE_USER.equalsIgnoreCase(rows.get(backward).getRole())) {
                    backward--;
                }
                start = Math.max(backward, 0);
            }
        }

        if (start >= rows.size()) {
            log.info("[chat] 历史按字符预算截断后无完整轮次，本次不带历史 totalChars={}", total);
            return java.util.List.of();
        }
        if (start > 0) {
            log.info("[chat] 历史按字符预算截断 预算={} 原={} 条 保留={} 条",
                    HISTORY_MAX_CHARS, rows.size(), rows.size() - start);
        }
        return start == 0 ? rows : rows.subList(start, rows.size());
    }
}
