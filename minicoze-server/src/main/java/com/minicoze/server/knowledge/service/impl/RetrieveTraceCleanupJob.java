package com.minicoze.server.knowledge.service.impl;

import com.minicoze.server.knowledge.mapper.RetrieveTraceMapper;
import java.time.LocalDateTime;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * retrieve_trace 保留期清理（评测预埋期保留 90 天，运维按月清理）。
 */
@Component
public class RetrieveTraceCleanupJob {

    private static final Logger log = LoggerFactory.getLogger(RetrieveTraceCleanupJob.class);

    private final RetrieveTraceMapper retrieveTraceMapper;

    @Value("${minicoze.knowledge.retrieve-trace-retention-days:90}")
    private int retentionDays;

    public RetrieveTraceCleanupJob(RetrieveTraceMapper retrieveTraceMapper) {
        this.retrieveTraceMapper = retrieveTraceMapper;
    }

    @Scheduled(cron = "0 0 3 1 * ?")
    public void purge() {
        int days = Math.max(retentionDays, 1);
        int deleted = retrieveTraceMapper.deleteOlderThan(LocalDateTime.now().minusDays(days));
        log.info("[knowledge] retrieve_trace 清理：删除 {} 条（保留 {} 天）", deleted, days);
    }
}