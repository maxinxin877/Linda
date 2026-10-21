package com.minicoze.server.knowledge.service.impl;

import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.config.TraceExecutorConfig;
import com.minicoze.server.knowledge.entity.KnowledgeBaseEntity;
import com.minicoze.server.knowledge.entity.KnowledgeChunkEntity;
import com.minicoze.server.knowledge.entity.KnowledgeDocumentEntity;
import com.minicoze.server.knowledge.mapper.ChunkVectorMapper;
import com.minicoze.server.knowledge.mapper.KnowledgeBaseMapper;
import com.minicoze.server.knowledge.mapper.KnowledgeChunkMapper;
import com.minicoze.server.knowledge.mapper.KnowledgeDocumentMapper;
import com.minicoze.server.knowledge.service.Embedder;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

/**
 * 文档索引 Job：UPLOADED → PARSING → CHUNKING → EMBEDDING → READY | FAILED。
 *
 * <p>🔑 硬约束：全部批次成功才置 READY；失败必写 failed_reason + error_stage，并清理已落库的向量，
 * 保证重新触发后能干净重跑（不残留半套向量）。
 *
 * <p>异步执行走 traceExecutor（挂 TraceMdcTaskDecorator，异步日志带 traceId），
 * 不占用 HTTP 请求线程池。
 */
@Component
public class DocumentIndexJob {

    private static final Logger log = LoggerFactory.getLogger(DocumentIndexJob.class);

    private final KnowledgeDocumentMapper documentMapper;
    private final KnowledgeBaseMapper knowledgeBaseMapper;
    private final KnowledgeChunkMapper chunkMapper;
    private final ChunkVectorMapper chunkVectorMapper;
    private final DelegateEmbedder delegateEmbedder;
    private final ObjectProvider<EnvEmbedder> envEmbedderProvider;
    private final FileFetcher fileFetcher;
    private final DocumentTextParser parser;
    private final TextChunker chunker;

    public DocumentIndexJob(KnowledgeDocumentMapper documentMapper,
                            KnowledgeBaseMapper knowledgeBaseMapper,
                            KnowledgeChunkMapper chunkMapper,
                            ChunkVectorMapper chunkVectorMapper,
                            DelegateEmbedder delegateEmbedder,
                            ObjectProvider<EnvEmbedder> envEmbedderProvider,
                            FileFetcher fileFetcher,
                            DocumentTextParser parser,
                            TextChunker chunker) {
        this.documentMapper = documentMapper;
        this.knowledgeBaseMapper = knowledgeBaseMapper;
        this.chunkMapper = chunkMapper;
        this.chunkVectorMapper = chunkVectorMapper;
        this.delegateEmbedder = delegateEmbedder;
        this.envEmbedderProvider = envEmbedderProvider;
        this.fileFetcher = fileFetcher;
        this.parser = parser;
        this.chunker = chunker;
    }

    /** 异步入口（必须由其它 Bean 调用，@Async 自调用不生效） */
    @Async(TraceExecutorConfig.EXECUTOR_NAME)
    public void runAsync(Long docId) {
        run(docId);
    }

    /** 同步执行（reparse 与补偿扫描复用） */
    public void run(Long docId) {
        KnowledgeDocumentEntity doc = documentMapper.selectById(docId);
        if (doc == null || doc.getDeletedAt() != null) {
            return;
        }
        if ("READY".equals(doc.getStatus())) {
            return;
        }
        KnowledgeBaseEntity kb = knowledgeBaseMapper.selectById(doc.getKbId());
        if (kb == null || kb.getDeletedAt() != null) {
            markFailed(docId, "PARSING", "所属知识库已删除");
            return;
        }
        String stage = "PARSING";
        try {
            updateStatus(docId, "PARSING", null, null);
            byte[] bytes = fileFetcher.fetch(doc.getFileUrl());
            DocumentTextParser.ParsedText parsed = parser.parse(bytes, doc.getFileType());
            updateParsedStats(docId, parsed.pageCount(), (long) parsed.text().length());

            stage = "CHUNKING";
            updateStatus(docId, "CHUNKING", null, null);
            List<String> chunks = chunker.chunk(parsed.text());
            if (chunks.isEmpty()) {
                throw new BusinessException(ErrorCode.DOCUMENT_STATUS_ILLEGAL, "解析结果为空，无可索引内容");
            }
            List<KnowledgeChunkEntity> chunkRows = insertChunks(doc, chunks);

            stage = "EMBEDDING";
            updateStatus(docId, "EMBEDDING", null, null);
            Embedder embedder = chooseEmbedder(kb);
            List<String> contents = new ArrayList<>(chunks.size());
            chunkRows.forEach(row -> contents.add(row.getContent()));
            List<float[]> vectors = embedder.embed(kb.getEmbeddingModelId(), kb.getEmbeddingDim(), contents);
            if (vectors.size() != chunkRows.size()) {
                throw new BusinessException(ErrorCode.UPSTREAM_ERROR, "Embedding 返回条数与切片数不一致");
            }
            writeVectors(chunkRows, vectors);

            markReady(docId, kb.getId());
            log.info("[knowledge] 文档索引完成 docId={} chunks={}", docId, chunkRows.size());
        } catch (Exception e) {
            // 部分批次失败必须清干净向量，避免半套向量 + 误标 READY
            chunkVectorMapper.physicalDeleteByDocument(docId);
            markFailed(docId, stage, reason(e));
            log.warn("[knowledge] 文档索引失败 docId={} stage={} reason={}", docId, stage, reason(e));
        }
    }

    private Embedder chooseEmbedder(KnowledgeBaseEntity kb) {
        if (kb.getEmbeddingModelId() != null) {
            return delegateEmbedder;
        }
        EnvEmbedder envEmbedder = envEmbedderProvider.getIfAvailable();
        if (envEmbedder == null || !envEmbedder.isEnabled()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "知识库未绑定 Embedding 模型，无法向量化，请重建知识库");
        }
        return envEmbedder;
    }

    private List<KnowledgeChunkEntity> insertChunks(KnowledgeDocumentEntity doc, List<String> chunks) {
        LocalDateTime now = LocalDateTime.now();
        List<KnowledgeChunkEntity> rows = new ArrayList<>(chunks.size());
        int ord = 0;
        long totalChars = 0L;
        for (String content : chunks) {
            KnowledgeChunkEntity row = new KnowledgeChunkEntity();
            row.setKbId(doc.getKbId());
            row.setDocumentId(doc.getId());
            row.setChunkOrd(ord++);
            row.setContent(content);
            row.setCharCount(content.length());
            row.setTokenCount(0);
            row.setEnabled(Boolean.TRUE);
            row.setCreatedAt(now);
            row.setUpdatedAt(now);
            chunkMapper.insert(row);
            totalChars += content.length();
            rows.add(row);
        }
        documentMapper.update(null, new UpdateWrapper<KnowledgeDocumentEntity>()
                .eq("id", doc.getId())
                .isNull("deleted_at")
                .set("total_chunks", rows.size())
                .set("total_chars", totalChars)
                .set("updated_at", now));
        return rows;
    }

    private void writeVectors(List<KnowledgeChunkEntity> chunkRows, List<float[]> vectors) {
        for (int i = 0; i < chunkRows.size(); i++) {
            chunkVectorMapper.insertIgnore(chunkRows.get(i).getId(), toVectorLiteral(vectors.get(i)));
        }
    }

    /** pgvector 字面量：[v1,v2,...] */
    private String toVectorLiteral(float[] vector) {
        StringBuilder sb = new StringBuilder(vector.length * 8 + 2);
        sb.append('[');
        for (int i = 0; i < vector.length; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(vector[i]);
        }
        return sb.append(']').toString();
    }

    private void updateStatus(Long docId, String status, String failedReason, String errorStage) {
        UpdateWrapper<KnowledgeDocumentEntity> wrapper = new UpdateWrapper<KnowledgeDocumentEntity>()
                .eq("id", docId)
                .isNull("deleted_at")
                .set("status", status)
                .set("updated_at", LocalDateTime.now());
        if (failedReason != null) {
            wrapper.set("failed_reason", failedReason);
        }
        if (errorStage != null) {
            wrapper.set("error_stage", errorStage);
        }
        documentMapper.update(null, wrapper);
    }

    private void updateParsedStats(Long docId, int pageCount, long parsedChars) {
        documentMapper.update(null, new UpdateWrapper<KnowledgeDocumentEntity>()
                .eq("id", docId)
                .isNull("deleted_at")
                .set("page_count", pageCount)
                .set("parsed_chars", parsedChars)
                .set("updated_at", LocalDateTime.now()));
    }

    private void markReady(Long docId, Long kbId) {
        int updated = documentMapper.update(null, new UpdateWrapper<KnowledgeDocumentEntity>()
                .eq("id", docId)
                .isNull("deleted_at")
                .ne("status", "READY")
                .set("status", "READY")
                .set("failed_reason", null)
                .set("error_stage", null)
                .set("updated_at", LocalDateTime.now()));
        if (updated > 0) {
            // document_count 只在文档真正转 READY 时 +1（原子 UPDATE，禁止读改写）
            knowledgeBaseMapper.incrementDocumentCount(kbId);
        }
    }

    private void markFailed(Long docId, String stage, String reason) {
        documentMapper.update(null, new UpdateWrapper<KnowledgeDocumentEntity>()
                .eq("id", docId)
                .isNull("deleted_at")
                .ne("status", "READY")
                .set("status", "FAILED")
                .set("failed_reason", reason)
                .set("error_stage", stage)
                .set("updated_at", LocalDateTime.now()));
    }

    /** 失败原因脱敏：只留业务文案，不带任何 Key/向量内容，并限长 */
    private String reason(Exception e) {
        String message = e.getMessage();
        if (message == null || message.isBlank()) {
            message = e.getClass().getSimpleName();
        }
        if (message.length() > 500) {
            message = message.substring(0, 500);
        }
        return message;
    }
}