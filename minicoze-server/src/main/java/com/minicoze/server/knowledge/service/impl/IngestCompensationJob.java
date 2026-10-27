package com.minicoze.server.knowledge.service.impl;

import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.minicoze.server.knowledge.entity.KnowledgeDocumentEntity;
import com.minicoze.server.knowledge.mapper.KnowledgeDocumentMapper;
import java.time.LocalDateTime;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 入库超时补偿：
 * <ul>
 *   <li>UPLOADED 超过 uploaded-timeout-minutes 仍未迁移 → FAILED(error_stage=PARSING，超时)</li>
 *   <li>在途（PARSING/CHUNKING/EMBEDDING）超过 index-timeout-minutes 未完成 → FAILED(error_stage=EMBEDDING)</li>
 * </ul>
 * 前端约定：轮询 60 次（约 2min）仍未 READY 转人工重试；服务端兜底判失败。
 */
@Component
public class IngestCompensationJob {

    private static final Logger log = LoggerFactory.getLogger(IngestCompensationJob.class);

    private final KnowledgeDocumentMapper documentMapper;

    @Value("${minicoze.knowledge.uploaded-timeout-minutes:30}")
    private int uploadedTimeoutMinutes;

    @Value("${minicoze.knowledge.index-timeout-minutes:30}")
    private int indexTimeoutMinutes;

    public IngestCompensationJob(KnowledgeDocumentMapper documentMapper) {
        this.documentMapper = documentMapper;
    }

    @Scheduled(initialDelay = 60_000L, fixedDelay = 600_000L)
    public void compensate() {
        LocalDateTime now = LocalDateTime.now();
        markStale(documentMapper.selectStaleUploaded(now.minusMinutes(Math.max(uploadedTimeoutMinutes, 1))),
                "PARSING", "登记后超时未开始解析（超过 " + uploadedTimeoutMinutes + " 分钟），可调用 reparse 重试");
        markStale(documentMapper.selectStaleProcessing(now.minusMinutes(Math.max(indexTimeoutMinutes, 1))),
                "EMBEDDING", "索引处理超时（超过 " + indexTimeoutMinutes + " 分钟未完成），可调用 reparse 重试");
    }

    private void markStale(List<KnowledgeDocumentEntity> stale, String stage, String reason) {
        for (KnowledgeDocumentEntity doc : stale) {
            documentMapper.update(null, new UpdateWrapper<KnowledgeDocumentEntity>()
                    .eq("id", doc.getId())
                    .isNull("deleted_at")
                    .ne("status", "READY")
                    .ne("status", "FAILED")
                    .set("status", "FAILED")
                    .set("failed_reason", reason)
                    .set("error_stage", stage)
                    .set("updated_at", LocalDateTime.now()));
            log.warn("[knowledge] 索引超时补偿：docId={} status={} stage={}", doc.getId(), doc.getStatus(), stage);
        }
    }
}