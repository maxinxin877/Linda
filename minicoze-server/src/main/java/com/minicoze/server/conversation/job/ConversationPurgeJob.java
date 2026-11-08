package com.minicoze.server.conversation.job;

import java.time.LocalDateTime;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.minicoze.server.conversation.entity.ConversationEntity;
import com.minicoze.server.conversation.mapper.AgentTraceMapper;
import com.minicoze.server.conversation.mapper.ConversationMapper;
import com.minicoze.server.conversation.mapper.ConversationPurgeLogMapper;
import com.minicoze.server.conversation.mapper.MessageMapper;
import com.minicoze.server.conversation.util.Ids;

/**
 * 会话回收站清理：两段式，先打标后删除。
 *
 * <p>为什么不在到期当天直接删：
 * 会话与会话消息一旦物理删除就无法恢复。cron 配错、保留期算错、保留期配置被误改，
 * 任何一个都会造成不可逆的数据丢失。所以拆成两段：
 * - 第一段（每天）：只给到期会话打 {@code purge_scheduled_at} 标记，不删任何数据
 * - 第二段（每天）：只删标记已满缓冲期的会话
 * 缓冲期（默认 7 天）就是人工介入窗口：发现不对，改配置、清标记，数据还在。
 *
 * <p>链路数据（agent_trace）刻意不删：它是观测数据，价值独立于会话是否存在，
 * 保留才能事后回答「这个用户那段时间调用了什么」。代价是 conversation_id 变悬空，
 * 由 TraceService 在详情里兜底成 null。
 */
@Component
public class ConversationPurgeJob {

    private static final Logger log = LoggerFactory.getLogger(ConversationPurgeJob.class);

    /** 单批删除上限：一次删太多会长时间锁表，影响在线对话 */
    private static final int BATCH_SIZE = 500;

    /** 打标与实际删除之间的缓冲天数 */
    private static final int BUFFER_DAYS = 7;

    private final ConversationMapper conversationMapper;
    private final MessageMapper messageMapper;
    private final AgentTraceMapper agentTraceMapper;
    private final ConversationPurgeLogMapper purgeLogMapper;

    /** 保留期。与 ConversationServiceImpl 用同一个配置项，避免两处口径不一致 */
    @Value("${minicoze.conversation.retention-days:30}")
    private int retentionDays;

    /** 开关：配成 "-" 可整体停用，用于上线初期只观察不删除 */
    @Value("${minicoze.conversation.purge-enabled:true}")
    private boolean purgeEnabled;

    public ConversationPurgeJob(ConversationMapper conversationMapper,
                                MessageMapper messageMapper,
                                AgentTraceMapper agentTraceMapper,
                                ConversationPurgeLogMapper purgeLogMapper) {
        this.conversationMapper = conversationMapper;
        this.messageMapper = messageMapper;
        this.agentTraceMapper = agentTraceMapper;
        this.purgeLogMapper = purgeLogMapper;
    }

    /**
     * 每天 03:30 执行，错开 knowledge 的 03:00。
     *
     * 两段放在同一个任务里连续跑：先打标，再删「早就打过期标记」的那批。
     * 当天的标记不会在同一天被删掉，天然满足缓冲期。
     */
    @Scheduled(cron = "${minicoze.conversation.purge-cron:0 30 3 * * ?}")
    public void run() {
        if (!purgeEnabled) {
            log.info("[conversation] 清理任务已停用（purge-enabled=false），跳过");
            return;
        }
        int marked = markCandidates();
        int purged = purgeReady();
        if (marked > 0 || purged > 0) {
            log.info("[conversation] 回收站清理完成：新打标 {} 条，实际删除 {} 条（保留 {} 天 + 缓冲 {} 天）",
                    marked, purged, retentionDays, BUFFER_DAYS);
        }
    }

    /** 第一段：给删除时间超过保留期的会话打候选标记 */
    int markCandidates() {
        LocalDateTime cutoff = LocalDateTime.now().minusDays(Math.max(retentionDays, 1));
        return conversationMapper.markPurgeCandidates(cutoff, LocalDateTime.now());
    }

    /** 第二段：删除标记已满缓冲期的候选会话 */
    int purgeReady() {
        LocalDateTime cutoff = LocalDateTime.now().minusDays(BUFFER_DAYS);
        java.util.List<ConversationEntity> ready =
                conversationMapper.selectPurgeReady(cutoff, BATCH_SIZE);

        int purged = 0;
        for (ConversationEntity entity : ready) {
            purged += purgeOne(entity);
        }
        return purged;
    }

    /**
     * 删除单个会话。
     *
     * 顺序固定：先记审计 → 再删消息 → 最后删会话。
     * 审计放在最前，是为了即使后续步骤抛异常，也能查出「这条被处理过」。
     * 反复重跑安全：每一步都按 id 幂等。
     */
    private int purgeOne(ConversationEntity entity) {
        try {
            int messageCount = (int) messageMapper.countByConversation(entity.getId());
            int traceCount = (int) agentTraceMapper.countByConversation(entity.getId());

            purgeLogMapper.insert(
                    Ids.nextId(),
                    entity.getId(),
                    entity.getUserId(),
                    entity.getAgentId(),
                    messageCount,
                    traceCount,
                    entity.getDeletedAt(),
                    LocalDateTime.now());

            messageMapper.deleteByConversation(entity.getId());
            conversationMapper.purgeById(entity.getId());
            return 1;
        } catch (RuntimeException e) {
            // 单条失败不影响同批其他会话；下一次任务会重新捡起它
            log.warn("[conversation] 清理会话失败 conversationId={} reason={}",
                    entity.getId(), e.toString());
            return 0;
        }
    }
}
