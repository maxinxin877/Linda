package com.minicoze.server.conversation.job;

import com.minicoze.server.conversation.mapper.AgentTraceMapper;
import com.minicoze.server.conversation.mapper.MessageMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 回收「终态没收上」的残留链路。
 *
 * 为什么必须有这个任务：终态写入是「先抢占、后写库」（见 StreamOutcome）。
 * 抢占是内存 CAS，落库在之后——中间这段时间进程被 kill、容器被重启、
 * 或 streamExecutor 关停超时（awaitTermination 30s），链路就永久停在
 * agent_trace.status=RUNNING、message.status=STREAMING。
 *
 * 实测证据：2026-11-12 查库发现两条 22 天前遗留的 RUNNING 记录，
 * 没有任何机制会回收它们。用户侧表现为「那个会话一直显示正在生成」。
 *
 * 用 TIMEOUT 而不是 FAILED/ABORTED：
 *   - ABORTED 是用户主动中断，不是这种情况
 *   - FAILED 是业务失败，需要人查原因
 *   - 收尾机制自己没跑完是第三类，单独一个状态才能统计出它的频次
 */
@Component
public class StaleTraceReclaimJob {

    private static final Logger log = LoggerFactory.getLogger(StaleTraceReclaimJob.class);

    /** 每批处理条数：与既有 PurgeJob 同量级，避免一次锁太多行 */
    private static final int BATCH_SIZE = 200;

    /** 单次任务最多处理几批，防止积压时长时间占用 */
    private static final int MAX_BATCHES = 10;

    private final AgentTraceMapper agentTraceMapper;
    private final MessageMapper messageMapper;

    /**
     * 多久没动就认定是残留。
     *
     * 必须大于单条链路的最长生命周期（SSE 300s + 收尾余量），否则会误伤
     * 正在正常跑的长对话。这里取 30 分钟，是 300s 的 6 倍，留足余量。
     */
    private final long staleMinutes;

    public StaleTraceReclaimJob(
            AgentTraceMapper agentTraceMapper,
            MessageMapper messageMapper,
            @Value("${minicoze.trace.reclaim-stale-minutes:30}") long staleMinutes) {
        this.agentTraceMapper = agentTraceMapper;
        this.messageMapper = messageMapper;
        this.staleMinutes = staleMinutes;
    }

    /** 每 10 分钟扫一次：残留数据不影响业务正确性，只影响展示，不必太频繁 */
    @Scheduled(cron = "${minicoze.trace.reclaim-cron:0 */10 * * * ?}")
    public void reclaim() {
        LocalDateTime cutoff = LocalDateTime.now().minusMinutes(staleMinutes);
        int total = 0;
        for (int batch = 0; batch < MAX_BATCHES; batch++) {
            List<String> stale = agentTraceMapper.selectStaleRunning(cutoff, BATCH_SIZE);
            if (stale.isEmpty()) {
                break;
            }
            int done = reclaimBatch(stale);
            total += done;
            if (stale.size() < BATCH_SIZE) {
                break;
            }
        }
        if (total > 0) {
            log.warn("[trace-reclaim] 回收残留链路 {} 条（超过 {} 分钟未收尾）", total, staleMinutes);
        }
    }

    private int reclaimBatch(List<String> traceIds) {
        int done = 0;
        for (String traceId : traceIds) {
            try {
                // 先收 message 再收 trace：反过来如果 trace 先变成 TIMEOUT，
                // 用户刷新会看到「链路已结束但消息还在生成」的中间态。
                messageMapper.abortAssistantByTraceId(traceId, "FAILED", "");
                int n = agentTraceMapper.markStaleTimeout(traceId, "50401",
                        "收尾超时：链路在 " + staleMinutes + " 分钟内未写入终态，由定时任务回收",
                        LocalDateTime.now());
                done += Math.max(n, 0);
            } catch (Exception ex) {
                // 单条失败不影响其余：下一轮会再扫到它
                log.warn("[trace-reclaim] 回收失败 traceId={} msg={}", traceId, ex.getMessage());
            }
        }
        return done;
    }
}
