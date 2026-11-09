package com.minicoze.server.conversation.job;

import java.time.LocalDateTime;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.minicoze.server.conversation.entity.AgentTraceEntity;
import com.minicoze.server.conversation.mapper.ApiTracePurgeMapper;
import com.minicoze.server.conversation.util.Ids;

/**
 * 外部 SDK/API 链路保留期清理。
 *
 * <p>只清 {@code trace_source = 'SDK_API'} 的链路，浏览器对话（WEB_UI）不在此范围。
 * 外部调用量大且格式统一，长期堆在 agent_trace 里会拖慢所有链路查询；
 * 而它们又不属于「用户自己的对话历史」，保留期设短一些更合理。
 *
 * <p>为什么单独一个任务、不复用 {@link ConversationPurgeJob}：
 * 两者删除维度不同 —— 会话清理按 conversation_id 删会话，会把消息一起删；
 * SDK 链路根本没有会话（conversation_id 恒为 NULL），它是按 trace_id 删链路。
 * 混在一个任务里，条件一旦写混就会误删用户对话。
 *
 * <p>🔴 与 {@link ConversationPurgeJob} 的关键差异：那个任务<b>刻意不删 agent_trace</b>
 * （链路是观测数据，独立于会话存在）；而本任务<b>必须</b>删 agent_trace 本体，
 * 因为它清理的对象就是链路本身。
 *
 * <p>不做两段式缓冲，直接按保留期删除。理由：链路是调用日志而非用户数据，
 * 误删的代价远低于误删会话；且 SDK 调用方自己也有记录，不像对话那样只此一份。
 * 仍在提供 {@code purge-enabled} 开关，上线初期可以先关掉观察。
 */
@Component
public class ApiTracePurgeJob {

    private static final Logger log = LoggerFactory.getLogger(ApiTracePurgeJob.class);

    /** 单批删除上限：一次删太多会长时间持锁，影响在线 SDK 调用 */
    private static final int BATCH_SIZE = 500;

    private final ApiTracePurgeMapper purgeMapper;

    /** 保留期（天），与配置项同名，默认 30 */
    @Value("${minicoze.trace.api-retention-days:30}")
    private int retentionDays;

    /** 总开关，配成 false 可整体停用 */
    @Value("${minicoze.trace.purge-enabled:true}")
    private boolean purgeEnabled;

    public ApiTracePurgeJob(ApiTracePurgeMapper purgeMapper) {
        this.purgeMapper = purgeMapper;
    }

    /**
     * RUNNING 兜底天数。
     *
     * 正常链路几秒到几分钟就结束。停留超过这个时长还是 RUNNING，说明进程崩溃或
     * 收尾逻辑没走到，它永远不会自己变成终态。实测库里有 3 条已经 RUNNING 了 40 天。
     *
     * 兜底设为保留期的一半，且至少 1 天：既保证「运行中的链路不会被误删」，
     * 又保证卡死的链路最终能被回收，不会成为永久垃圾。
     */
    private int runningGraceDays() {
        return Math.max(Math.max(retentionDays, 1) / 2, 1);
    }

    /**
     * 每天 04:00 执行。
     *
     * 错开其他清理任务：knowledge 是 03:00，conversation 是 03:30。
     * 三个任务串行跑，避免同时删表争锁把数据库拖住。
     */
    @Scheduled(cron = "${minicoze.trace.purge-cron:0 0 4 * * ?}")
    public void run() {
        if (!purgeEnabled) {
            log.info("[trace] SDK 链路清理已停用（purge-enabled=false），跳过");
            return;
        }
        int purged = purgeExpired();
        if (purged > 0) {
            log.info("[trace] SDK 链路清理完成：删除 {} 条（保留 {} 天）", purged, retentionDays);
        }
    }

    /** 删除到期的 SDK 链路及其下钻记录，返回删除条数 */
    int purgeExpired() {
        int days = Math.max(retentionDays, 1);
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime cutoff = now.minusDays(days);
        // RUNNING 兜底：比保留期更早的时限，只排除「近期还在跑」的链路
        LocalDateTime runningCutoff = now.minusDays(runningGraceDays());

        List<AgentTraceEntity> expired =
                purgeMapper.selectExpiredSdkTraces(cutoff, runningCutoff, BATCH_SIZE);

        int purged = 0;
        for (AgentTraceEntity trace : expired) {
            purged += purgeOne(trace);
        }
        return purged;
    }

    /**
     * 删除单条链路。
     *
     * 顺序：先记审计 → 再删下钻子表 → 最后删链路本体。
     * 审计放最前，即使后续抛异常也能查出「这条被处理过」。
     * 每步都按 trace_id 幂等，重跑安全。
     */
    private int purgeOne(AgentTraceEntity trace) {
        String traceId = trace.getTraceId();
        try {
            purgeMapper.insertPurgeLog(
                    Ids.nextId(),
                    traceId,
                    trace.getUserId(),
                    trace.getAgentId(),
                    trace.getTraceSource(),
                    purgeMapper.countPluginInvocations(traceId),
                    purgeMapper.countRetrieveTraces(traceId),
                    purgeMapper.countWorkflowRuns(traceId),
                    purgeMapper.countApiCallLogs(traceId),
                    trace.getStartedAt(),
                    LocalDateTime.now());

            // 先删子表再删主表：当前虽无外键约束，但保证任何时刻都不出现悬空引用
            purgeMapper.deletePluginInvocations(traceId);
            purgeMapper.deleteRetrieveTraces(traceId);
            purgeMapper.deleteWorkflowRuns(traceId);
            purgeMapper.deleteApiCallLogs(traceId);

            // deleteTrace 带 trace_source='SDK_API' 条件：万一并发下这行被改过来源，
            // 这里会匹配 0 行而不是误删 WEB_UI 链路
            return purgeMapper.deleteTrace(traceId) > 0 ? 1 : 0;
        } catch (RuntimeException e) {
            // 单条失败不影响同批其他链路；下次任务会重新捡起它
            log.warn("[trace] 清理 SDK 链路失败 traceId={} reason={}", traceId, e.toString());
            return 0;
        }
    }
}
