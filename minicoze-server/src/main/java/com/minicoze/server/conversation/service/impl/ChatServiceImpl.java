package com.minicoze.server.conversation.service.impl;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.constant.MessageStatus;
import com.minicoze.server.common.constant.TraceConstants;
import com.minicoze.server.common.constant.TraceSource;
import com.minicoze.server.common.constant.TraceStatus;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.common.model.AgentRuntimeContext;
import com.minicoze.server.file.entity.FileEntity;
import com.minicoze.server.file.service.FileService;
import com.minicoze.server.common.model.agent.AgentInfo;
import com.minicoze.server.common.model.agent.AgentMetaBundle;
import com.minicoze.server.conversation.dto.ChatRequestDTO;
import com.minicoze.server.conversation.entity.AgentTraceEntity;
import com.minicoze.server.conversation.entity.MessageAttachmentEntity;
import com.minicoze.server.conversation.entity.ConversationEntity;
import com.minicoze.server.conversation.entity.MessageEntity;
import com.minicoze.server.conversation.mapper.MessageAttachmentMapper;
import com.minicoze.server.conversation.service.AgentConfigService;
import com.minicoze.server.conversation.service.AgentInfoProvider;
import com.minicoze.server.conversation.service.AgentRunSummary;
import com.minicoze.server.conversation.service.ChatPrepare;
import com.minicoze.server.conversation.service.ChatService;
import com.minicoze.server.conversation.service.ConversationService;
import com.minicoze.server.conversation.service.MessageService;
import com.minicoze.server.conversation.service.SeqAllocatorService;
import com.minicoze.server.conversation.service.TraceService;
import com.minicoze.server.conversation.util.Ids;

/** {@link ChatService} 实现。三段事务铁律的落地处。 */
@Service
public class ChatServiceImpl implements ChatService {

    private static final Logger log = LoggerFactory.getLogger(ChatServiceImpl.class);

    /** 会话标题兜底：首句前 30 字 */
    private static final int TITLE_MAX = 30;

    /** 输入落库上限（message.content 与 agent_trace.input_text 同为 TEXT，统一截断） */
    private static final int CONTENT_MAX = 4000;

    /**
     * 流式总时长上限（秒）。
     *
     * 必须与 {@code ChatController.SSE_TIMEOUT_MS}（300s）保持一致。两处分开放是
     * 因为 Service 不依赖 Controller；不同步会让错误文案里的秒数与实际超时时间不符。
     */
    private static final int STREAM_TIMEOUT_SECONDS = 300;

    /** 附件类型，与 message_attachment.kind 的 CHECK 约束取值一致 */
    private static final String KIND_IMAGE = "IMAGE";
    private static final String KIND_DOCUMENT = "DOCUMENT";

    private final ConversationService conversationService;
    private final MessageService messageService;
    private final SeqAllocatorService seqAllocator;
    private final TraceService traceService;
    private final AgentConfigService agentConfigService;

    /** 附件记录。与 message 同事务写入，见 prepare() */
    private final MessageAttachmentMapper messageAttachmentMapper;

    /**
     * 文件服务（file 模块）。
     *
     * 跨模块只注入 Service 接口，不注入 FileMapper：本模块不该知道
     * sys_file 的表结构，也不该绕过它自己做可见性判断。
     */
    private final FileService fileService;

    /** Agent 配置提供者（核心 A 实现）。用 ObjectProvider：核心 A 未接入时应用仍要能启动 */
    private final ObjectProvider<AgentInfoProvider> agentInfoProvider;

    public ChatServiceImpl(ConversationService conversationService,
                           MessageService messageService,
                           SeqAllocatorService seqAllocator,
                           TraceService traceService,
                           AgentConfigService agentConfigService,
                           MessageAttachmentMapper messageAttachmentMapper,
                           FileService fileService,
                           ObjectProvider<AgentInfoProvider> agentInfoProvider) {
        this.conversationService = conversationService;
        this.messageService = messageService;
        this.seqAllocator = seqAllocator;
        this.traceService = traceService;
        this.agentConfigService = agentConfigService;
        this.messageAttachmentMapper = messageAttachmentMapper;
        this.fileService = fileService;
        this.agentInfoProvider = agentInfoProvider;
    }

    /**
     * 准备阶段单事务。
     *
     * REQUIRES_NEW：本方法由 Controller 直接调用（无外层事务），显式声明是为让意图明确，
     * 并防止将来有人在事务里调它时意外加入外层。
     */
    @Override
    @Transactional(rollbackFor = Exception.class, propagation = Propagation.REQUIRES_NEW)
    public ChatPrepare prepare(ChatRequestDTO req, String traceId, Long userId) {
        // 🔴 必须放在最前面：本方法全程跑在请求线程且持会话行锁，
        //    这段时间前端连 start 帧都收不到。测晚了会把真正的空白期漏掉。
        long prepareStartNanos = System.nanoTime();

        if (req == null) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "请求体不能为空");
        }
        /*
          content 与附件「至少一个」非空。

          DTO 层不能再写 @NotBlank：用户完全可以只丢一张图、一个字都不打，
          这时 content 为空但本轮仍是一条合法消息。强制非空会逼前端编造一句
          「看看这张图」，污染历史记录（用户明明没说过这句话）。

          两者都空才是真正的空请求。
        */
        boolean hasText = req.content() != null && !req.content().isBlank();
        boolean hasAttachment = req.hasAttachments();
        if (!hasText && !hasAttachment) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "content 与附件不能同时为空");
        }
        if (req.agentId() == null) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "agentId 不能为空");
        }

        String content = truncate(req.content(), CONTENT_MAX);
        Long agentId = req.agentId();

        // 有 conversationId → 校验归属与 Agent 一致性；无 → 新建会话（延迟创建，没有「创建会话」接口）
        boolean isNew = req.conversationId() == null;
        Long conversationId;
        if (isNew) {
            conversationId = Ids.nextId();
            LocalDateTime now = LocalDateTime.now();
            ConversationEntity conv = new ConversationEntity();
            conv.setId(conversationId);
            conv.setAgentId(agentId);
            conv.setUserId(userId);
            conv.setTitle(resolveTitle(content));
            conv.setIsPreview(req.isPreviewFlag());
            conv.setCreatedAt(now);
            conv.setUpdatedAt(now);
            // 必须先插会话：agent_trace.conversation_id 是 NOT NULL，顺序不可调换
            conversationService.insert(conv);
        } else {
            Long cid = req.conversationId();
            // 用带 FOR UPDATE 的版本：锁住会话行，串行化同一会话的 seq 分配。
            //    不锁的话两个并发请求 SELECT MAX(seq) 会拿到同一个值 → 撞号。
            ConversationEntity conv = conversationService.requireActiveForUpdate(cid, userId);
            // Agent 不一致对外统一 40400，不泄露「该会话属于别的 Agent」这一事实
            if (!conv.getAgentId().equals(agentId)) {
                throw new BusinessException(ErrorCode.NOT_FOUND);
            }
            conversationId = cid;
        }

        // Agent 配置只查一次：后续 historyTurns / buildContext 全部复用
        AgentInfoProvider infoProvider = agentInfoProvider.getIfAvailable();
        AgentInfo agentInfo = infoProvider == null
                ? null
                : infoProvider.find(agentId, req.isPreviewFlag());

        // 用 buildForTrace 而不是 build：本方法在事务 + 会话行锁（FOR UPDATE）内，
        //    而 build 会调 ModelConnectionProvider 做「查库 + AES 解密 apiKey」两跳 IO。
        //    prepare 只需要 versionId / modelId / modelName（都是落库字段），
        //    这三者从 AgentInfo 直接可取，解密留到 streamTo 阶段（那里不在事务内）。
        AgentRuntimeContext.AgentConfig config =
                agentConfigService.buildForTrace(agentInfo, agentId);

        // seq 一次分配两个：分两次调用各自 SELECT MAX(seq)，同事务内可能拿到同一个值 → 自撞号
        List<Integer> seqs = seqAllocator.nextSeqs(conversationId, 2);
        int userSeq = seqs.get(0);
        int assistantSeq = seqs.get(1);

        /*
          附件先校验并预取，再落 userMsg。

          顺序不能反：如果先 insert(userMsg) 再校验附件，那么附件 id 非法
          或不属于当前用户时会「已经写了一条消息然后才报错」。虽然 prepare
          有事务能回滚，但把校验放在任何写操作之前是更稳的做法 —— 不依赖
          事务边界，也不给「万一事务配置被改」留隐患。

          预取 FileEntity 而不是只校验 id：后面构造附件记录要 file 的
          fileName / mimeType，同一份数据不查两遍。
        */

        List<FileEntity> attachmentFiles = hasAttachment
                ? resolveAttachmentFiles(req.attachmentIds(), userId)
                : List.of();

        MessageEntity userMsg = new MessageEntity();
        userMsg.setId(Ids.nextId());
        userMsg.setConversationId(conversationId);
        userMsg.setAgentVersionId(config.versionId());
        userMsg.setRole("USER");
        userMsg.setContent(content);
        userMsg.setStatus(MessageStatus.COMPLETED);
        userMsg.setCreatedAt(LocalDateTime.now());
        userMsg.setTraceId(traceId);
        userMsg.setSeq(userSeq);
        messageService.insert(userMsg);

        // 附件记录与 message 同事务写入：要么都有、要么都没有。
        // 附件文件已经在前面校验并预取过，这里只做组装与落库。
        for (MessageAttachmentEntity att : buildAttachments(
                attachmentFiles, userMsg.getId(), conversationId)) {
            messageAttachmentMapper.insert(att);
        }


        // assistant 占位必须【立即落库】：前端中途刷新也能看到气泡（status=STREAMING）
        MessageEntity assistMsg = new MessageEntity();
        assistMsg.setId(Ids.nextId());
        assistMsg.setConversationId(conversationId);
        assistMsg.setAgentVersionId(config.versionId());
        assistMsg.setRole("ASSISTANT");
        assistMsg.setContent("");
        assistMsg.setStatus(MessageStatus.STREAMING);
        assistMsg.setCreatedAt(LocalDateTime.now());
        assistMsg.setTraceId(traceId);
        assistMsg.setSeq(assistantSeq);
        messageService.insert(assistMsg);

        // 链路必须放在会话之后（conversation_id NOT NULL）
        AgentTraceEntity trace = new AgentTraceEntity();
        trace.setTraceId(traceId);
        trace.setConversationId(conversationId);
        trace.setAgentId(agentId);
        trace.setUserId(userId);
        trace.setTraceSource(TraceSource.WEB_UI);
        trace.setStatus(TraceStatus.RUNNING);
        trace.setInputText(content);
        trace.setModelId(config.modelId());
        trace.setModelName(config.modelName());
        trace.setPromptTokens(0);
        trace.setCompletionTokens(0);
        trace.setTotalTokens(0);
        trace.setLlmCallCount(0);
        trace.setToolCallCount(0);
        trace.setReferenceCount(0);
        // prepare 耗时在这里就已知：它在链路表的插入语句里一并落库，
        // 不必等到收尾。好处是即便本轮后续失败/超时，这段空白期仍然被记录下来了
        trace.setPrepareCostMs((int) TimeUnit.NANOSECONDS.toMillis(
                System.nanoTime() - prepareStartNanos));
        trace.setStartedAt(LocalDateTime.now());
        trace.setCreatedAt(LocalDateTime.now());
        trace.setUpdatedAt(LocalDateTime.now());
        try {
            traceService.initRunning(trace);
        } catch (DuplicateKeyException ex) {
            // trace_id 是主键 → 天然幂等键。断网重试复用同一 traceId 会撞这里。
            log.warn("[chat] traceId 已存在，判定为重复提交 traceId={}", traceId);
            throw new BusinessException(ErrorCode.DUPLICATE_SUBMIT);
        }

        int prepareCostMs = (int) TimeUnit.NANOSECONDS.toMillis(
                System.nanoTime() - prepareStartNanos);

        return new ChatPrepare(conversationId, agentId, userId, userMsg.getId(), assistMsg.getId(),
                assistantSeq, traceId, isNew,
                // 两个字段不能合成一个：userContent 是发给模型的完整输入，
                //    firstUserText 只是 30 字标题素材。曾把后者当输入传给模型，
                //    导致超 30 字的提问被静默截断（落库是全量，所以从历史里看不出来）。
                content,
                truncate(content, TITLE_MAX),
                agentInfo,
                // 本方法入口处的起始时刻到这里为止，都是「前端还收不到任何字节」的空白期。
                // 恒为正数（至少 0），不需要判空——它一定被测量过。
                prepareCostMs);
    }

    /** 终态成功（单事务） */
    @Override
    @Transactional(rollbackFor = Exception.class, propagation = Propagation.REQUIRES_NEW)
    public void finish(ChatPrepare prep, String aggregatedText, AgentRunSummary summary) {
        // 老入口不提供压缩耗时：落 null（与历史数据同义），不填 0
        doFinish(prep, aggregatedText, summary, null);
    }

    @Override
    @Transactional(rollbackFor = Exception.class, propagation = Propagation.REQUIRES_NEW)
    public void finish(ChatPrepare prep, String aggregatedText, AgentRunSummary summary,
                       Integer compressCostMs) {
        doFinish(prep, aggregatedText, summary, compressCostMs);
    }

    private void doFinish(ChatPrepare prep, String aggregatedText, AgentRunSummary summary,
                          Integer compressCostMs) {
        AgentRunSummary s = (summary == null) ? AgentRunSummary.empty() : summary;

        // completeAssistant 带 WHERE status='STREAMING'，返回 false 说明被中断接口抢先写过——
        //    此时必须放弃本次写入，否则用户点停止的结果会被 SUCCEEDED 覆盖
        boolean won = messageService.completeAssistant(prep.assistantMessageId(),
                aggregatedText == null ? "" : aggregatedText,
                s.modelName(), s.tokenUsage(),
                MessageStatus.COMPLETED, s.durationMs(), s.ttftMs(), null);
        if (!won) {
            log.info("[chat] assistant 消息已被中断抢先收尾，放弃写终态 traceId={}", prep.traceId());
            return;
        }

        traceService.finish(prep.traceId(), TraceStatus.SUCCEEDED,
                s.promptTokens(), s.completionTokens(), s.totalTokens(),
                s.llmCallCount(), s.toolCallCount(), s.toolFailedCount(), s.referenceCount(),
                s.ttftMs(), s.durationMs(),
                s.modelId(), s.modelName(), null, null,
                // 思考 token 与结束原因：链路页据此识别「被 max_tokens 截断」，
                // 否则一轮正文为空但 status=SUCCEEDED 的记录无从解释
                s.reasoningTokens(), s.finishReason(),
                // 首响应（含思维链）：与 ttftMs 并列入库，不再只存「答案开始时间」
                s.firstReasoningMs(),
                // 本轮压缩耗时：0 表示未触发压缩，null 表示调用方不提供
                compressCostMs,
                // 无 token 标记：区分「单 token 回答」与「压根没出内容」的唯一信号
                s.noToken());

        conversationService.touch(prep.conversationId(), prep.traceId());
    }

    /** 终态失败（单事务）。中断、异常走这里；超时走 {@link #timeout} */
    @Override
    @Transactional(rollbackFor = Exception.class, propagation = Propagation.REQUIRES_NEW)
    public void fail(ChatPrepare prep, String partialText, Integer code, String errorMessage) {
        // 部分内容也落库：用户看到「已生成到一半」比什么都没有强
        boolean won = messageService.completeAssistant(prep.assistantMessageId(),
                partialText == null ? "" : partialText,
                null, null, MessageStatus.FAILED, null, null, errorMessage);
        if (!won) {
            return;   // 已被中断抢先写过，不覆盖
        }
        traceService.finish(prep.traceId(), TraceStatus.FAILED,
                null, null, null, null, null, null, null, null,
                null, null, code == null ? null : String.valueOf(code), errorMessage);
        conversationService.touch(prep.conversationId(), prep.traceId());
    }

    /** 终态超时（单事务）。与 fail 的唯一差别是 trace 写 TIMEOUT */
    @Override
    @Transactional(rollbackFor = Exception.class, propagation = Propagation.REQUIRES_NEW)
    public void timeout(ChatPrepare prep, String partialText) {
        // message 用 FAILED：message 的 CHECK 约束只有 STREAMING/COMPLETED/FAILED/ABORTED 四态，
        // 没有 TIMEOUT。超时对「这条消息」而言就是失败，对「这条链路」才是 TIMEOUT。
        boolean won = messageService.completeAssistant(prep.assistantMessageId(),
                partialText == null ? "" : partialText,
                null, null, MessageStatus.FAILED, null, null,
                "生成超时（超过 " + (STREAM_TIMEOUT_SECONDS) + "s）");
        if (!won) {
            return;   // 已被别的路径抢先写过，不覆盖
        }
        traceService.finish(prep.traceId(), TraceStatus.TIMEOUT,
                null, null, null, null, null, null, null, null,
                null, null, String.valueOf(ErrorCode.AGENT_TIMEOUT.getCode()),
                ErrorCode.AGENT_TIMEOUT.getMessage());
        conversationService.touch(prep.conversationId(), prep.traceId());
    }

    /**
     * 中断：链路 RUNNING → ABORTED，同时把 assistant 占位消息收尾为 ABORTED。
     *
     * 两处都必须写。只改 trace 不改 message，message 会停在 STREAMING 直到流线程
     * 自然结束再被写成 COMPLETED —— 变成「trace=ABORTED 但 message=COMPLETED」，
     * 前端按 message 状态渲染就看不到"已中止"。
     */
    @Override
    @Transactional(rollbackFor = Exception.class, propagation = Propagation.REQUIRES_NEW)
    public boolean abort(String traceId, Long conversationId, Long userId) {
        // 先抢链路终态：返回 true 说明是本次中断生效
        boolean won = traceService.abort(traceId, userId);
        if (won) {
            log.info("[chat] 链路已中断 traceId={} conversationId={}", traceId, conversationId);
            // 该 trace 下的 assistant 消息收尾。用影响行数判断是否存在，
            // 不再额外查一次库（走 idx_msg_trace，开销可忽略）
            int n = messageService.abortAssistantByTraceId(traceId);
            log.info("[chat] 中断收尾 assistant 消息 {} 条 traceId={}", n, traceId);
        } else {
            log.info("[chat] 链路已终态，中断无效（可能已完成）traceId={}", traceId);
        }
        return won;
    }

    private String truncate(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() <= max ? s : s.substring(0, max);
    }

    /**
     * 会话标题。
     *
     * 用户可能只传附件不打字，此时 content 为空 —— 直接截取会得到空标题，
     * 会话列表里显示成一片空白，用户根本认不出哪个是哪个。
     *
     * 有文字就用文字；没有就给一个能辨认的占位（带附件数量，
     * 让「传了两张图的会话」和「传了一个文档的会话」还能区分开）。
     */
    private String resolveTitle(String content) {
        String trimmed = truncate(content, TITLE_MAX);
        if (!trimmed.isBlank()) {
            return trimmed;
        }
        // 走到这里说明本轮只有附件（prepare 已保证 content 与附件至少一个非空）
        return "附件对话";
    }

    /**
     * 校验附件 id 并预取文件记录。
     *
     * 为什么单独拆出来、在写任何数据之前调用：附件 id 非法或不属于当前用户时
     * 必须**在落 message 之前**就报错。如果先写消息再校验，虽然 prepare 有事务
     * 能回滚，但那是依赖事务配置；把校验前置后，这个正确性不再取决于「事务注释
     * 有没有被人改掉」。
     *
     * 顺带把 FileEntity 取出来：后面构造附件记录要用 fileName / mimeType，
     * 同一份数据不查两遍。
     *
     * @return 与 rawIds 顺序一致的 FileEntity 列表
     */
    private List<FileEntity> resolveAttachmentFiles(List<String> rawIds, Long userId) {
        List<FileEntity> files = new ArrayList<>(rawIds.size());
        for (String raw : rawIds) {
            Long fileId;
            try {
                // 浏览器出入参统一用字符串：雪花 id 超过 2^53，走 JSON number 会丢精度
                fileId = Long.parseLong(raw);
            } catch (NumberFormatException ex) {
                throw new BusinessException(ErrorCode.PARAM_INVALID, "附件 id 非法：" + raw);
            }

            FileEntity file = fileService.findVisible(fileId, userId);
            if (file == null) {
                // 「不存在」与「无权访问」合并为同一个错误，不泄露文件归属
                throw new BusinessException(ErrorCode.PARAM_INVALID, "附件不存在或无权访问");
            }
            files.add(file);
        }
        return files;
    }

    /**
     * 由已校验的文件记录构造附件行。
     *
     * kind 由 sys_file.mime_type 判定而不是扩展名：扩展名可伪造
     * （把 .exe 改名成 .png 是常见绕过手法），mime 是上传时服务端写入的。
     */
    private List<MessageAttachmentEntity> buildAttachments(
            List<FileEntity> files, Long messageId, Long conversationId) {
        List<MessageAttachmentEntity> result = new ArrayList<>(files.size());
        LocalDateTime now = LocalDateTime.now();
        for (FileEntity file : files) {
            MessageAttachmentEntity att = new MessageAttachmentEntity();
            att.setId(Ids.nextId());
            att.setMessageId(messageId);
            att.setConversationId(conversationId);
            att.setFileId(file.getId());
            att.setFileName(file.getFileName());
            att.setKind(isImageMime(file.getMimeType()) ? KIND_IMAGE : KIND_DOCUMENT);
            // 视觉描述由组装上下文阶段回填（那里不在事务内，可以等网络）
            att.setVisionSummary(null);
            att.setVisionFailed(false);
            att.setCreatedAt(now);
            result.add(att);
        }
        return result;
    }

    private boolean isImageMime(String mimeType) {
        return mimeType != null && mimeType.toLowerCase().startsWith("image/");
    }
}
