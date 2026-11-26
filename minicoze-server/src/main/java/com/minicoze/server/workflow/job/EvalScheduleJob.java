package com.minicoze.server.workflow.job;

import com.minicoze.server.workflow.service.EvalService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 定时评测的扫描器。
 *
 * 只做一件事：每 60 秒问一次「有没有到期的配置」，真正的执行交给 EvalService
 * （它必须复用起批次那条路径，否则定时跑的批次和手动跑的字段口径会慢慢分叉）。
 *
 * 为什么用 fixedDelay 而不是 cron：评测本身是分钟级的事，60 秒的扫描粒度足够；
 * fixedDelay 还能保证上一次扫完再等 60 秒，不会在库慢的时候叠加任务。
 */
@Component
public class EvalScheduleJob {

    private static final Logger log = LoggerFactory.getLogger(EvalScheduleJob.class);

    private final EvalService evalService;
    private final boolean enabled;

    public EvalScheduleJob(EvalService evalService,
                           @Value("${minicoze.workflow.eval-schedule-enabled:true}") boolean enabled) {
        this.evalService = evalService;
        this.enabled = enabled;
    }

    @Scheduled(fixedDelayString = "${minicoze.workflow.eval-schedule-interval-ms:60000}", initialDelay = 30000)
    public void tick() {
        if (!enabled) {
            return;
        }
        try {
            int triggered = evalService.runDueSchedules();
            if (triggered > 0) {
                log.info("定时评测本轮触发 {} 个配置", triggered);
            }
        } catch (RuntimeException ex) {
            // 扫描本身失败（例如连库抖动）不能把调度线程打死：@Scheduled 任务抛异常后
            // 只会记日志并继续，但把堆栈自己打出来更容易定位是哪一类失败
            log.error("定时评测扫描失败", ex);
        }
    }
}
