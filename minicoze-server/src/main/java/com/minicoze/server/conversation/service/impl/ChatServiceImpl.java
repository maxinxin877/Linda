package com.minicoze.server.conversation.service.impl;

import java.time.LocalDateTime;
import java.util.List;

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
import com.minicoze.server.common.constant.TraceStatus;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.common.model.AgentRuntimeContext;
import com.minicoze.server.common.model.agent.AgentInfo;
import com.minicoze.server.common.model.agent.AgentMetaBundle;
import com.minicoze.server.conversation.dto.ChatRequestDTO;
import com.minicoze.server.conversation.entity.AgentTraceEntity;
import com.minicoze.server.conversation.entity.ConversationEntity;
import com.minicoze.server.conversation.entity.MessageEntity;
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

    private final ConversationService conversationService;
    private final MessageService messageService;
    private final SeqAllocatorService seqAllocator;
    private final TraceService traceService;
    private final AgentConfigService agentConfigService;

    /** Agent 配置提供者（核心 A 实现）。🔴 用 ObjectProvider：核心 A 未接入时应用仍要能启动 */
    private final ObjectProvider<AgentInfoProvider> agentInfoProvider;

    public ChatServiceImpl(ConversationService conversationService,
                           MessageService messageService,
                           SeqAllocatorService seqAllocator,
                           TraceService traceService,
                           AgentConfigService agentConfigService,
                           ObjectProvider<AgentInfoProvider> agentInfoProvider) {
        this.conversationService = conversationService;
        this.messageService = messageService;
        this.seqAllocator = seqAllocator;
        this.traceService = traceService;
        this.agentConfigService = agentConfigService;
        this.agentInfoProvider = agentInfoProvider;
    }

    /**
     * 🔴 铁律①：准备阶段单事务。
     *
     * REQUIRES_NEW：本方法由 Controller 直接调用（无外层事务），显式声明是为让意图明确，
     * 并防止将来有人在事务里调它时意外加入外层。
     */
    @Override
    @Transactional(rollbackFor = Exception.class, propagation = Propagation.REQUIRES_NEW)
    public ChatPrepare prepare(ChatRequestDTO req, String traceId, Long userId) {
        if (req == null || req.content() == null || req.content().isBlank()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "content 不能为空");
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
            conv.setTitle(truncate(content, TITLE_MAX));
            conv.setIsPreview(req.isPreviewFlag());
            conv.setCreatedAt(now);
            conv.setUpdatedAt(now);
            // 🔴 必须先插会话：agent_trace.conversation_id 是 NOT NULL，顺序不可调换
            conversationService.insert(conv);
        } else {
            Long cid = req.conversationId();
            // 🔴 用带 FOR UPDATE 的版本：锁住会话行，串行化同一会话的 seq 分配。
            //    不锁的话两个并发请求 SELECT MAX(seq) 会拿到同一个值 → 撞号。
            ConversationEntity conv = conversationService.requireActiveForUpdate(cid, userId);
            // Agent 不一致对外统一 40400，不泄露「该会话属于别的 Agent」这一事实
            if (!conv.getAgentId().equals(agentId)) {
                throw new BusinessException(ErrorCode.NOT_FOUND);
            }
            conversationId = cid;
        }

        // 🔴 Agent 配置只查一次：后续 historyTurns / buildContext 全部复用
        AgentInfoProvider infoProvider = agentInfoProvider.getIfAvailable();
        AgentInfo agentInfo = infoProvider == null
                ? null
                : infoProvider.find(agentId, req.isPreviewFlag());

        // ⚠️ 传空 bundle：prepare 全程在事务 + 会话行锁内，绝不能在此发起工具元数据查询——
        //    等 500ms 等于把行锁多握 500ms，同会话并发请求会全堵在 FOR UPDATE 上。
        AgentRuntimeContext.AgentConfig config =
                agentConfigService.build(agentInfo, AgentMetaBundle.empty());

        // seq 一次分配两个：分两次调用各自 SELECT MAX(seq)，同事务内可能拿到同一个值 → 自撞号
        List<Integer> seqs = seqAllocator.nextSeqs(conversationId, 2);
        int userSeq = seqs.get(0);
        int assistantSeq = seqs.get(1);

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

        // 🔴 assistant 占位必须【立即落库】：前端中途刷新也能看到气泡（status=STREAMING）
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

        // 🔴 链路必须放在会话之后（conversation_id NOT NULL）
        AgentTraceEntity trace = new AgentTraceEntity();
        trace.setTraceId(traceId);
        trace.setConversationId(conversationId);
        trace.setAgentId(agentId);
        trace.setUserId(userId);
        trace.setTraceSource("WEB_UI");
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
        trace.setStartedAt(LocalDateTime.now());
        trace.setCreatedAt(LocalDateTime.now());
        trace.setUpdatedAt(LocalDateTime.now());
        try {
            traceService.initRunning(trace);
        } catch (DuplicateKeyException ex) {
            // 🔴 trace_id 是主键 → 天然幂等键。断网重试复用同一 traceId 会撞这里。
            log.warn("[chat] traceId 已存在，判定为重复提交 traceId={}", traceId);
            throw new BusinessException(ErrorCode.DUPLICATE_SUBMIT);
        }

        return new ChatPrepare(conversationId, agentId, userId, userMsg.getId(), assistMsg.getId(),
                assistantSeq, config.versionId(), traceId, isNew, truncate(content, TITLE_MAX),
                agentInfo);
    }

    /** 🔴 铁律③：终态成功（单事务） */
    @Override
    @Transactional(rollbackFor = Exception.class, propagation = Propagation.REQUIRES_NEW)
    public void finish(ChatPrepare prep, String aggregatedText, AgentRunSummary summary) {
        AgentRunSummary s = (summary == null) ? AgentRunSummary.empty() : summary;

        // 🔴 completeAssistant 带 WHERE status='STREAMING'，返回 false 说明被中断接口抢先写过——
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
                s.llmCallCount(), s.toolCallCount(), s.referenceCount(),
                s.ttftMs(), s.durationMs(),
                s.modelId(), s.modelName(), null, null);

        conversationService.touch(prep.conversationId(), prep.traceId());
    }

    /** 🔴 铁律③：终态失败（单事务）。中断、异常、超时统一走这里 */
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

    @Override
    public boolean abort(String traceId, Long conversationId, Long userId) {
        // 先抢链路终态：返回 true 说明是本次中断生效，流应被断开
        boolean won = traceService.abort(traceId, userId);
        if (won) {
            log.info("[chat] 链路已中断 traceId={} conversationId={}", traceId, conversationId);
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
}
