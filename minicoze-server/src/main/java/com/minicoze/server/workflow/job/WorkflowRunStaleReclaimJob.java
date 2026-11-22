package com.minicoze.server.workflow.job;

import java.time.LocalDateTime;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.minicoze.server.workflow.mapper.WorkflowRunReclaimMapper;

/**
 * 回收停在 running 收不了尾的运行时与节点记录。
 *
 * 为什么要补这个：引擎为了不长时间持锁，刻意不在流式执行期间开事务
 * （AGENTS「三段事务」约束），节点行的 insert(running) 与 update(终态)
 * 因此是两次独立提交。进程重启、容器被 kill、JVM 崩溃都会让某行永远停在
 * running —— 前端一直转圈、统计里多一次「永不结束的运行」，而且它永远不会
 * 自己好。这个任务就是补上「事务没覆盖到的那一段」。
 *
 * 为什么不用「整段包事务」来解决：外部调用（LLM、插件）动辄几十秒，
 * 包事务会长时间持锁，直接违反项目的硬约束；边界不清时更危险。
 */
@Component
public class WorkflowRunStaleReclaimJob {

    private static final Logger log = LoggerFactory.getLogger(WorkflowRunStaleReclaimJob.class);

    /** 单批上限：残留属异常路径，数量少，批量小一点避免长时间持锁 */
    private static final int BATCH_SIZE = 200;

    /** 单次最多处理几批，防止一次任务把库拖住 */
    private static final int MAX_BATCHES = 10;

    private final WorkflowRunReclaimMapper reclaimMapper;

    /**
     * 多久没动就认定是残留。
     *
     * 必须大于单次运行的上限（默认 run-timeout 120s，最长也不会超过几分钟），
     * 否则会误伤正在跑的运行。取 30 分钟等于上限的 15 倍，留足余量。
     */
    private final long staleMinutes;

    public WorkflowRunStaleReclaimJob(
            WorkflowRunReclaimMapper reclaimMapper,
            @Value("${minicoze.workflow.reclaim-stale-minutes:30}") long staleMinutes) {
        this.reclaimMapper = reclaimMapper;
        this.staleMinutes = staleMinutes;
    }

    /**
     * 每 10 分钟扫一次。
     *
     * 残留数据只影响展示与统计，不影响业务正确性，频率不必更高；
     * 与 trace 的回收任务同频但错开分钟（trace 在整 10 分），避免同时扫两张表。
     */
    @Scheduled(cron = "${minicoze.workflow.reclaim-cron:0 5,15,25,35,45,55 * * * ?}")
    public void reclaim() {
        LocalDateTime cutoff = LocalDateTime.now().minusMinutes(staleMinutes);
        int total = 0;
        for (int batch = 0; batch < MAX_BATCHES; batch++) {
            List<Long> stale = reclaimMapper.selectStaleRunning(cutoff, BATCH_SIZE);
            if (stale.isEmpty()) {
                break;
            }
            total += reclaimBatch(stale);
            if (stale.size() < BATCH_SIZE) {
                break;
            }
        }
        if (total > 0) {
            log.warn("[workflow-reclaim] 回收残留运行 {} 条（超过 {} 分钟未收尾）", total, staleMinutes);
        }
    }

    private int reclaimBatch(List<Long> runIds) {
        int done = 0;
        for (Long runId : runIds) {
            try {
                String message = "运行中断：超过 " + staleMinutes + " 分钟未写入终态，由定时任务回收";
                LocalDateTime now = LocalDateTime.now();
                // 先收节点再收主记录：否则详情页会出现「运行已失败、节点还在跑」的中间态
                reclaimMapper.markStaleNodes(runId, message, now);
                int updated = reclaimMapper.markStaleRun(runId, message, now);
                done += Math.max(updated, 0);
            } catch (RuntimeException e) {
                // 单条失败不影响其余：下一轮会再扫到它
                log.warn("[workflow-reclaim] 回收失败 runId={} msg={}", runId, e.toString());
            }
        }
        return done;
    }
}
