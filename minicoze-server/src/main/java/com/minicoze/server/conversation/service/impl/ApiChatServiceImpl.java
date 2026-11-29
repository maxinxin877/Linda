package com.minicoze.server.conversation.service.impl;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.constant.TraceSource;
import com.minicoze.server.common.constant.TraceStatus;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.common.model.AgentRuntimeContext;
import com.minicoze.server.common.model.agent.AgentInfo;
import com.minicoze.server.common.model.agent.AgentMetaBundle;
import com.minicoze.server.conversation.dto.ApiChatMessageDTO;
import com.minicoze.server.conversation.dto.ApiChatRequestDTO;
import com.minicoze.server.conversation.entity.AgentTraceEntity;
import com.minicoze.server.conversation.service.AgentConfigService;
import com.minicoze.server.conversation.service.AgentInfoProvider;
import com.minicoze.server.conversation.service.AgentRunSummary;
import com.minicoze.server.conversation.service.ApiChatPrepare;
import com.minicoze.server.conversation.service.ApiChatService;
import com.minicoze.server.conversation.service.TraceService;

/**
 * {@link ApiChatService} 实现：外部链路的三段事务。
 *
 * 刻意不复用 {@link ChatServiceImpl}：主链路要建会话、分配 seq、插两条消息、校验会话归属，
 * 外部链路只插链路。合成一个方法会长出大量 {@code if (isExternal)} 分支。
 */
@Service
public class ApiChatServiceImpl implements ApiChatService {

    private static final Logger log = LoggerFactory.getLogger(ApiChatServiceImpl.class);

    /** 输入落库上限，与 agent_trace.input_text 对齐 */
    private static final int CONTENT_MAX = 4000;

    /**
     * 历史消息条数硬上限（兜底）。
     *
     * 与 Agent 配置的 {@code historyTurns} 是两个概念：本上限是防炸内存的最后一道闸，
     * 与「几轮对话」无关。一条消息可达 4000 字符，1 万条约 40MB，加上模型侧再放大一次就 OOM。
     * 取 400 条 ≈ 200 轮，已高于 {@code MAX_HISTORY_TURNS}(100) 的两倍，正常流量触不到。
     */
    private static final int HISTORY_MAX_MESSAGES = 400;

    /** E→Python 约定的 role 名，Python 侧会转小写给 OpenAI */
    private static final String ROLE_USER = "USER";
    private static final String ROLE_ASSISTANT = "ASSISTANT";
    private static final String ROLE_SYSTEM = "SYSTEM";

    private static final String SYSTEM_SEPARATOR = "\n\n";

    private final TraceService traceService;
    private final AgentConfigService agentConfigService;

    /** 核心 A 提供者。用 ObjectProvider：未接入时应用仍要能启动 */
    private final ObjectProvider<AgentInfoProvider> agentInfoProvider;

    public ApiChatServiceImpl(TraceService traceService,
                              AgentConfigService agentConfigService,
                              ObjectProvider<AgentInfoProvider> agentInfoProvider) {
        this.traceService = traceService;
        this.agentConfigService = agentConfigService;
        this.agentInfoProvider = agentInfoProvider;
    }

    /**
     * 单事务，只插 agent_trace 一行。
     *
     * 本方法内有两处 IO（查 Agent 配置、查模型连接），但外部链路无行锁
     * （不碰 conversation、不分配 seq），不会堵住其他请求。
     */
    @Override
    @Transactional(rollbackFor = Exception.class, propagation = Propagation.REQUIRES_NEW)
    public ApiChatPrepare begin(ApiChatRequestDTO req, String traceId, Long userId) {
        if (req == null || req.agentId() == null) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "agentId 不能为空");
        }
        if (req.messages() == null || req.messages().isEmpty()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "messages 不能为空");
        }
        if (userId == null) {
            // Controller 已校验过，此处兜底：user_id 列 NOT NULL，脏值比报错更难查
            throw new BusinessException(ErrorCode.PARAM_INVALID, "X-User-Id 不能为空");
        }

        Long agentId = req.agentId();
        NormalizedMessages normalized = normalize(req.messages());

        AgentInfoProvider infoProvider = agentInfoProvider.getIfAvailable();
        // 硬编码 false：外部只能跑正式发布版，草稿是半成品不能暴露给客户
        AgentInfo agentInfo = infoProvider == null
                ? null
                : infoProvider.find(agentId, false, req.publishedVersionId());

        checkOwnership(agentInfo, userId, agentId);

        // 调用方的 system 不进 messages，合并进 systemPrompt
        AgentInfo mergedInfo = mergeSystemPrompt(agentInfo, normalized.systemText());

        // 历史兜底截断。用 mergedInfo 而非 agentInfo：systemPrompt 的合并不影响 historyTurns，
        // 但取同一个对象可避免「两个变量代表同一份配置」的歧义
        List<AgentRuntimeContext.AgentMessage> history =
                trimHistory(normalized.history(), agentConfigService.historyTurns(mergedInfo), traceId);

        // 只取 modelId / modelName 两个落库字段，故不解密凭据、不查工具元数据。
        // 外部链路虽然无行锁（不碰 conversation、不分配 seq），但同样不该为落库去解密 apiKey
        // ——streamTo 阶段会用完整配置重建上下文
        AgentRuntimeContext.AgentConfig config =
                agentConfigService.buildForTrace(mergedInfo, agentId);

        String inputText = truncate(normalized.lastUserText(), CONTENT_MAX);
        LocalDateTime now = LocalDateTime.now();

        AgentTraceEntity trace = new AgentTraceEntity();
        trace.setTraceId(traceId);
        // 外部调用无会话概念，该列已由 V1.4.2 改为可空
        trace.setConversationId(null);
        trace.setAgentId(agentId);
        trace.setUserId(userId);
        trace.setTraceSource(TraceSource.SDK_API);
        trace.setStatus(TraceStatus.RUNNING);
        trace.setInputText(inputText);
        trace.setModelId(config.modelId());
        trace.setModelName(config.modelName());
        // 显式给 0：MyBatis-Plus 的 null 跳过策略会让 DB 默认值生效，语义上不如显式清楚
        trace.setPromptTokens(0);
        trace.setCompletionTokens(0);
        trace.setTotalTokens(0);
        trace.setLlmCallCount(0);
        trace.setToolCallCount(0);
        trace.setReferenceCount(0);
        trace.setStartedAt(now);
        trace.setCreatedAt(now);
        trace.setUpdatedAt(now);
        try {
            traceService.initRunning(trace);
        } catch (DuplicateKeyException ex) {
            // trace_id 是主键，天然是幂等键
            log.warn("[api-chat] traceId 已存在，判定为重复提交 traceId={}", traceId);
            throw new BusinessException(ErrorCode.DUPLICATE_SUBMIT);
        }

        log.info("[api-chat] 外部链路已就绪 traceId={} agentId={} userId={} history={}",
                traceId, agentId, userId, history.size());

        return new ApiChatPrepare(traceId, agentId, userId, mergedInfo, inputText, history);
    }

    @Override
    @Transactional(rollbackFor = Exception.class, propagation = Propagation.REQUIRES_NEW)
    public void finish(ApiChatPrepare prep, String aggregatedText, AgentRunSummary summary) {
        AgentRunSummary s = (summary == null) ? AgentRunSummary.empty() : summary;

        boolean won = traceService.finish(prep.traceId(), TraceStatus.SUCCEEDED,
                s.promptTokens(), s.completionTokens(), s.totalTokens(),
                s.llmCallCount(), s.toolCallCount(), s.toolFailedCount(), s.referenceCount(),
                s.ttftMs(), s.durationMs(),
                s.modelId(), s.modelName(), null, null,
                // 与网页对话同口径：外部 SDK 调用一样要能看出「这轮被截断了」
                s.reasoningTokens(), s.finishReason(),
                // 首响应（含思维链），两条入口口径必须一致，否则统计无法横向比较
                s.firstReasoningMs(),
                // 外部入口没有压缩环节，固定 0
                0,
                // 无 token 标记：外部入口同样要能识别「消耗了 token 却没产出」
                s.noToken());
        if (!won) {
            // 已被中断 / 超时回调抢先写过，不覆盖
            log.info("[api-chat] 链路已是终态，放弃写 SUCCEEDED traceId={}", prep.traceId());
            return;
        }
        // 无 message 表可写，只记长度不记内容（可能含隐私）
        log.info("[api-chat] 链路完成 traceId={} 输出 {} 字符 totalTokens={}",
                prep.traceId(), aggregatedText == null ? 0 : aggregatedText.length(), s.totalTokens());
    }

    @Override
    @Transactional(rollbackFor = Exception.class, propagation = Propagation.REQUIRES_NEW)
    public void fail(ApiChatPrepare prep, Integer code, String errorMessage) {
        boolean won = traceService.finish(prep.traceId(), TraceStatus.FAILED,
                null, null, null, null, null, null, null, null,
                null, null, code == null ? null : String.valueOf(code), errorMessage);
        if (!won) {
            log.info("[api-chat] 链路已是终态，放弃写 FAILED traceId={}", prep.traceId());
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class, propagation = Propagation.REQUIRES_NEW)
    public void timeout(ApiChatPrepare prep) {
        boolean won = traceService.finish(prep.traceId(), TraceStatus.TIMEOUT,
                null, null, null, null, null, null, null, null,
                null, null, String.valueOf(ErrorCode.AGENT_TIMEOUT.getCode()),
                ErrorCode.AGENT_TIMEOUT.getMessage());
        if (!won) {
            log.info("[api-chat] 链路已是终态，放弃写 TIMEOUT traceId={}", prep.traceId());
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class, propagation = Propagation.REQUIRES_NEW)
    public boolean abort(ApiChatPrepare prep) {
        // 与浏览器链路同理：调用方断连不是服务端故障，落 ABORTED 而非 FAILED。
        // 这条链路不落 message 表，所以不需要像 ChatServiceImpl 那样收尾 assistant 消息。
        boolean won = traceService.abort(prep.traceId(), prep.userId());
        if (won) {
            log.info("[api-chat] 链路已中断（调用方断连）traceId={}", prep.traceId());
        } else {
            log.info("[api-chat] 链路已终态，中断无效 traceId={}", prep.traceId());
        }
        return won;
    }

    /**
     * 归一化结果。
     *
     * @param history      历史消息（不含本轮输入）
     * @param lastUserText 本轮用户输入
     * @param systemText   调用方 system 内容，可能为空串
     */
    private record NormalizedMessages(List<AgentRuntimeContext.AgentMessage> history,
                                      String lastUserText,
                                      String systemText) {
    }

    /**
     * 把外部 messages 拆成「历史 + 本轮输入 + system 文本」。
     *
     * 本轮输入取最后一条 user。它之后只允许 system：若出现 assistant，
     * 模型还没看到本轮输入却已有回复，语义无法表达——报 40000 而非静默丢弃，
     * 否则调用方会以为多轮上下文生效了，实际每轮都从同一处开始。
     *
     * 多条 system 按序换行拼接：最终只有一个 systemPrompt 位置，丢任何一条
     * 都会让调用方的约束凭空消失。
     */
    private NormalizedMessages normalize(List<ApiChatMessageDTO> messages) {
        List<AgentRuntimeContext.AgentMessage> history = new ArrayList<>(messages.size());
        StringBuilder systemBuf = new StringBuilder();

        int lastUserIndex = -1;
        for (int i = messages.size() - 1; i >= 0; i--) {
            if (ROLE_USER.equalsIgnoreCase(trim(messages.get(i).role()))) {
                lastUserIndex = i;
                break;
            }
        }
        if (lastUserIndex < 0) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "messages 中必须包含至少一条 role=user 的消息");
        }
        for (int i = lastUserIndex + 1; i < messages.size(); i++) {
            if (!ROLE_SYSTEM.equalsIgnoreCase(trim(messages.get(i).role()))) {
                throw new BusinessException(ErrorCode.PARAM_INVALID,
                        "本轮输入（最后一条 user）之后不能再有 role=" + messages.get(i).role()
                                + " 的消息，只允许 system");
            }
        }

        String lastUserText = trim(messages.get(lastUserIndex).content());

        for (int i = 0; i < messages.size(); i++) {
            ApiChatMessageDTO m = messages.get(i);
            String role = trim(m.role());
            String content = m.content() == null ? "" : m.content();

            if (ROLE_SYSTEM.equalsIgnoreCase(role)) {
                // 不进 messages：Python 已按 systemPrompt 生成一条 system，再来一条会 400
                if (!content.isBlank()) {
                    if (systemBuf.length() > 0) {
                        systemBuf.append(SYSTEM_SEPARATOR);
                    }
                    systemBuf.append(content);
                }
                continue;
            }

            if (ROLE_USER.equalsIgnoreCase(role) || ROLE_ASSISTANT.equalsIgnoreCase(role)) {
                // 本轮输入由 buildContext 追加，不放 history
                if (i == lastUserIndex) {
                    continue;
                }
                // 空消息无意义，与 Python 侧跳过规则一致
                if (content.isBlank()) {
                    continue;
                }
                history.add(new AgentRuntimeContext.AgentMessage(
                        ROLE_USER.equalsIgnoreCase(role) ? ROLE_USER : ROLE_ASSISTANT,
                        content, null));
                continue;
            }

            // tool 需要配套 tool_call_id，一期不透传工具历史，硬塞会让模型 400
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "不支持的消息角色：role=" + m.role() + "（仅支持 user / assistant / system）");
        }

        return new NormalizedMessages(history, lastUserText, systemBuf.toString());
    }

    /**
     * 历史兜底截断。两道闸：Agent 配置的轮数、以及绝对条数上限。
     *
     * 外部链路的历史由调用方每次全量传入，E 侧不掌握会话，无法在查询层裁剪——
     * 只能在这里兜，否则「传多少发多少」是唯一能撑爆内存与 token 的入口。
     *
     * 截断点必须落在 user 上：history 是「user 问 / assistant 答」交替的序列，
     * 从中间切会让模型收到一段没有提问的「助手自说自话」，语义错乱且部分端点直接 400。
     * 所以从末尾往前数够 N 轮后，再向前找到最近的 user 边界才真正下刀。
     *
     * @param turns Agent 配置的历史轮数；0 表示明确不带历史，负值不会出现（已在上游归一）
     */
    private List<AgentRuntimeContext.AgentMessage> trimHistory(
            List<AgentRuntimeContext.AgentMessage> history, int turns, String traceId) {
        if (history == null || history.isEmpty()) {
            return List.of();
        }
        if (turns <= 0) {
            log.info("[api-chat] historyTurns=0，不带任何历史 traceId={} dropped={}",
                    traceId, history.size());
            return List.of();
        }

        int total = history.size();
        // 「轮」= 一问一答 = 2 条。按条数算出窗口后，再对齐 user 边界
        int limit = Math.min(turns * 2, HISTORY_MAX_MESSAGES);
        if (total <= limit) {
            return history;
        }

        int fromIndex = total - limit;
        // 向前对齐到最近的 user：命中即停，最多回溯到 0
        while (fromIndex > 0
                && !ROLE_USER.equalsIgnoreCase(history.get(fromIndex).role())) {
            fromIndex--;
        }
        List<AgentRuntimeContext.AgentMessage> trimmed = history.subList(fromIndex, total);

        log.info("[api-chat] 历史已截断 traceId={} turns={} 原={} 条 保留={} 条 丢弃={} 条",
                traceId, turns, total, trimmed.size(), fromIndex);
        return trimmed;
    }

    /**
     * 越权校验：Agent 是否属于调用方。
     *
     * api_key 只证明「你是谁」，不证明「Agent 是你的」。
     * {@code createdBy} 为 null 时放行：本地 dev 通道没有 Agent 表，
     * 判 null 拒绝对会把上游少一个字段放大成全部不可用。
     */
    private void checkOwnership(AgentInfo agentInfo, Long userId, Long agentId) {
        if (agentInfo == null) {
            return;
        }
        Long createdBy = agentInfo.createdBy();
        if (createdBy == null) {
            log.debug("[api-chat] createdBy 为空，跳过越权校验 agentId={} userId={}",
                    agentId, userId);
            return;
        }
        if (!createdBy.equals(userId)) {
            log.warn("[api-chat] 越权：Agent 不属于该用户 agentId={} createdBy={} userId={}",
                    agentId, createdBy, userId);
            // 40300 而非 40400：已通过 api_key 认证，属权限不足
            throw new BusinessException(ErrorCode.FORBIDDEN);
        }
    }

    /**
     * 把调用方的 system 合并进 Agent 配置的 systemPrompt。
     *
     * 顺序 Agent 配置在前、调用方在后：前者是产品定义的行为约束，优先级更高。
     *
     * 必须重建而非就地改：record 不可变，且原对象来自核心 A 的查询结果，
     * 就地可变会让合并值跨调用累积拼接。
     */
    private AgentInfo mergeSystemPrompt(AgentInfo info, String callerSystem) {
        if (info == null || callerSystem == null || callerSystem.isBlank()) {
            return info;
        }
        String base = info.systemPrompt() == null ? "" : info.systemPrompt();
        String merged = base.isBlank()
                ? callerSystem
                : base + SYSTEM_SEPARATOR + callerSystem;

        return new AgentInfo(
                info.versionId(),
                merged,
                info.modelConfigId(),
                info.modelProvider(),
                info.modelName(),
                info.temperature(),
                info.topP(),
                info.maxTokens(),
                info.historyTurns(),
                info.workflows(),
                info.kbs(),
                info.plugins(),
                info.createdBy());
    }

    private static String trim(String s) {
        return s == null ? "" : s.trim();
    }

    private String truncate(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() <= max ? s : s.substring(0, max);
    }
}
