package com.minicoze.server.workflow.job;

import java.time.LocalDateTime;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.minicoze.server.workflow.mapper.WorkflowRunPurgeMapper;

/**
 * 工作流运行记录的保留期清理。
 *
 * 为什么需要：workflow_run 与 workflow_run_node 是「每次点运行就写一批」的增长型表，
 * 实测单机联调一周就到 238 次运行、上千行节点明细。演示/长期使用后，运行列表、
 * 统计查询都会被历史数据拖慢，而半年前的运行详情没人会回头看。
 *
 * 为什么不能指望 trace 清理任务兜底：ApiTracePurgeJob 只清 {@code trace_source='SDK_API'}
 * 的链路，浏览器里点出来的运行是 WEB_UI 来源，永远不会进它的范围，只能在这里单独清。
 *
 * 为什么不建审计表：运行记录是调试日志而不是财务凭据，调用方自己也有操作记忆；
 * 删前把条数写进日志足够追查，多一张表反而多一次写放大。
 */
@Component
public class WorkflowRunPurgeJob {

    private static final Logger log = LoggerFactory.getLogger(WorkflowRunPurgeJob.class);

    /** 单批上限：一次删太多会长时间持锁，影响正在跑的工作流 */
    private static final int BATCH_SIZE = 200;

    private final WorkflowRunPurgeMapper purgeMapper;

    /** 保留期（天），与配置项同名，默认 30 */
    @Value("${minicoze.workflow.run-retention-days:30}")
    private int retentionDays;

    /** 总开关，配成 false 可整体停用（上线初期可先关掉观察） */
    @Value("${minicoze.workflow.purge-enabled:true}")
    private boolean purgeEnabled;

    public WorkflowRunPurgeJob(WorkflowRunPurgeMapper purgeMapper) {
        this.purgeMapper = purgeMapper;
    }

    /**
     * 每天错峰执行：trace 是 04:00、conversation 是 03:30，这里放 04:10，
     * 三个清理任务不撞在同一秒上抢表锁。
     */
    @Scheduled(cron = "${minicoze.workflow.purge-cron:0 10 4 * * ?}")
    public void run() {
        if (!purgeEnabled) {
            log.info("[workflow] 运行记录清理已停用（purge-enabled=false），跳过");
            return;
        }
        int purged = purgeExpired();
        if (purged > 0) {
            log.info("[workflow] 运行记录清理完成：删除 {} 条（保留 {} 天）", purged, retentionDays);
        }
    }

    /**
     * 删除到期的运行记录，返回删除条数。
     *
     * 可见性设为包级是为了让单测直接驱动它，不必等定时器。
     */
    int purgeExpired() {
        int days = Math.max(retentionDays, 1);
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime cutoff = now.minusDays(days);
        LocalDateTime runningCutoff = now.minusDays(runningGraceDays());

        List<Long> expired = purgeMapper.selectExpiredRunIds(cutoff, runningCutoff, BATCH_SIZE);

        int purged = 0;
        for (Long runId : expired) {
            try {
                long nodeCount = purgeMapper.countRunNodes(runId);
                // 先删节点明细再删主记录：任何时刻都不会出现「主记录没了、明细还在」的悬空数据
                purgeMapper.deleteRunNodes(runId);
                if (purgeMapper.deleteRun(runId) > 0) {
                    purged++;
                    log.debug("[workflow] 清理运行记录 runId={} nodes={} retentionDays={}", runId, nodeCount, days);
                }
            } catch (RuntimeException e) {
                // 单条失败不影响同批其它记录；下次任务会重新扫到它
                log.warn("[workflow] 清理运行记录失败 runId={} reason={}", runId, e.toString());
            }
        }
        return purged;
    }

    /**
     * 卡死记录的兜底期限。
     *
     * 正常运行的记录几秒到几分钟就会收尾；超过保留期一半还停在 running，说明进程
     * 崩在收尾之前，它永远不会自己变成终态。兜底设为保留期的一半且至少 1 天：
     * 既不误删正在跑的记录，又能把卡死的记录回收掉，不让它成为永久垃圾。
     */
    private int runningGraceDays() {
        return Math.max(Math.max(retentionDays, 1) / 2, 1);
    }
}
