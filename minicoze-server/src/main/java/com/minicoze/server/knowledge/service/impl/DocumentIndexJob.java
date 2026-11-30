package com.minicoze.server.knowledge.service.impl;

import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.config.TraceExecutorConfig;
import com.minicoze.server.knowledge.chunk.ChunkConfig;
import com.minicoze.server.knowledge.chunk.ChunkResult;
import com.minicoze.server.knowledge.chunk.DocumentChunker;
import com.minicoze.server.knowledge.chunk.EmbedContentBuilder;
import com.minicoze.server.knowledge.entity.KnowledgeBaseEntity;
import com.minicoze.server.knowledge.entity.KnowledgeChunkEntity;
import com.minicoze.server.knowledge.entity.KnowledgeDocumentEntity;
import com.minicoze.server.knowledge.mapper.ChunkVectorMapper;
import com.minicoze.server.knowledge.mapper.KnowledgeBaseMapper;
import com.minicoze.server.knowledge.mapper.KnowledgeChunkMapper;
import com.minicoze.server.knowledge.mapper.KnowledgeDocumentMapper;
import com.minicoze.server.knowledge.parser.DocumentCleaner;
import com.minicoze.server.knowledge.parser.ParseConfig;
import com.minicoze.server.knowledge.parser.ParsedDocument;
import com.minicoze.server.knowledge.parser.ParserRegistry;
import com.minicoze.server.knowledge.service.Embedder;
import com.minicoze.server.knowledge.support.VectorLiteral;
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
 * <p>🔑 硬约束：全部批次成功才置 READY；失败必写 failed_reason + error_stage，
 * 并只清理本次运行写入的向量与切片（不按文档删，否则会误删并发 Job 已写好的向量），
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
    private final EmbedderResolver embedderResolver;
    private final FileFetcher fileFetcher;
    private final ParserRegistry parserRegistry;
    private final DocumentChunker chunker;
    private final DocumentCleaner cleaner;
    private final EmbedContentBuilder embedContentBuilder;

    public DocumentIndexJob(KnowledgeDocumentMapper documentMapper,
                            KnowledgeBaseMapper knowledgeBaseMapper,
                            KnowledgeChunkMapper chunkMapper,
                            ChunkVectorMapper chunkVectorMapper,
                            EmbedderResolver embedderResolver,
                            FileFetcher fileFetcher,
                            ParserRegistry parserRegistry,
                            DocumentChunker chunker,
                            DocumentCleaner cleaner,
                            EmbedContentBuilder embedContentBuilder) {
        this.documentMapper = documentMapper;
        this.knowledgeBaseMapper = knowledgeBaseMapper;
        this.chunkMapper = chunkMapper;
        this.chunkVectorMapper = chunkVectorMapper;
        this.embedderResolver = embedderResolver;
        this.fileFetcher = fileFetcher;
        this.parserRegistry = parserRegistry;
        this.chunker = chunker;
        this.cleaner = cleaner;
        this.embedContentBuilder = embedContentBuilder;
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
        if (!claimForIndexing(docId)) {
            log.info("[knowledge] 文档索引跳过（状态不允许或已有任务在跑）docId={} status={}",
                    docId, doc.getStatus());
            return;
        }
        KnowledgeBaseEntity kb = knowledgeBaseMapper.selectById(doc.getKbId());
        if (kb == null || kb.getDeletedAt() != null) {
            markFailed(docId, "PARSING", "所属知识库已删除");
            return;
        }
        String stage = "PARSING";
        // catch 里要用，必须声明在 try 之外：记录本次运行实际写入的行
        List<KnowledgeChunkEntity> inserted = new ArrayList<>();
        try {
            // 抢占已把状态置成 PARSING，这里不再重复写
            byte[] bytes = fileFetcher.fetch(doc.getFileUrl());
            // 解析配置取文档上的快照（登记/reparse 时写下的）。
            // 🔴 必须在 parse 之前取：云端识别许可（cloudOcr/cloudVlm）是「解析时」的开关，
            //    parse_config 为 null（存量库）时 fromMap 返回 null = 全关，行为与上线前一致。
            ParseConfig parseConfig = ParseConfig.fromMap(doc.getParseConfig());
            ParsedDocument parsed = parserRegistry.parse(bytes, doc.getFileType(), parseConfig);
            // 清洗在 parse 之后、chunk 之前：清洗只删块/改文本，不改块页码，
            // 所以切片溯源（页码）不受影响。统计写入 warnings，便于解释「内容为什么少了」。
            DocumentCleaner.CleanResult cleaned = cleaner.cleanWithStats(parsed.blocks(), parseConfig);
            List<String> warnings = new ArrayList<>(parsed.warnings());
            String cleanSummary = cleanSummary(cleaned);
            if (!cleanSummary.isEmpty()) {
                warnings.add(cleanSummary);
            }
            ParsedDocument effective = parsed.withBlocks(cleaned.blocks());
            ParsedDocument parsedWithWarnings = new ParsedDocument(
                    parsed.fileType(), parsed.pageCount(), cleaned.blocks(),
                    parsed.strategy(), parsed.parseMs(), warnings);
            updateParsedStats(docId, parsedWithWarnings, (long) effective.toPlainText().length());

            stage = "CHUNKING";
            // 状态推进失败 = 文档已被软删：本次运行到此为止，不再往下写切片
            if (!updateStatus(docId, "CHUNKING", null, null)) {
                log.info("[knowledge] 文档已删除，索引中止 docId={}", docId);
                return;
            }
            // 切片配置取文档上的快照：登记/reparse 时写下的那套，库级默认后来改了也不影响它
            ChunkConfig config = ChunkConfig.fromMap(doc.getChunkConfig());
            List<ChunkResult> chunks = chunker.chunk(effective, config);
            if (chunks.isEmpty()) {
                throw new BusinessException(ErrorCode.DOCUMENT_STATUS_ILLEGAL, "解析结果为空，无可索引内容");
            }
            insertChunks(doc, chunks, inserted, parseConfig);
            // 插入期间文档被删：把自己写的切片/向量撤掉，不留孤儿行
            if (!isAlive(docId)) {
                log.info("[knowledge] 文档在切片期间被删除，回滚本次写入 docId={}", docId);
                cleanupPartialWrites(inserted);
                return;
            }

            stage = "EMBEDDING";
            if (!updateStatus(docId, "EMBEDDING", null, null)) {
                cleanupPartialWrites(inserted);
                return;
            }
            Embedder embedder = embedderResolver.resolve(kb);
            List<String> contents = new ArrayList<>(chunks.size());
            // 🔴 向量输入优先用 embed_content（表格双版本 / 上下文增强的产物）：
            //    为 null 时回退 content，与上线前逐字节一致
            inserted.forEach(row -> contents.add(embedText(row)));
            List<float[]> vectors = embedder.embed(kb.getEmbeddingModelId(), kb.getEmbeddingDim(), contents);
            if (vectors.size() != inserted.size()) {
                throw new BusinessException(ErrorCode.UPSTREAM_ERROR, "Embedding 返回条数与切片数不一致");
            }
            // 🔴 写向量前再确认一次「这次运行仍然有效」：补偿任务可能已把状态判成 FAILED，
            //    这时不能再写向量，更不能把状态翻回 READY
            if (!isStatus(docId, "EMBEDDING")) {
                log.info("[knowledge] 索引运行已失效（状态被改或已删除），放弃写向量 docId={}", docId);
                cleanupPartialWrites(inserted);
                return;
            }
            writeVectors(inserted, vectors);

            if (!markReady(docId, kb.getId())) {
                // 状态已不是 EMBEDDING（被补偿判失败或被并发改动）：不能翻 READY，撤掉本次写入
                log.warn("[knowledge] 状态已变化，未置 READY，撤销本次写入 docId={}", docId);
                cleanupPartialWrites(inserted);
                return;
            }
            log.info("[knowledge] 文档索引完成 docId={} chunks={}", docId, inserted.size());
        } catch (Exception e) {
            // 只清理本次运行写入的向量与 chunk：绝不按文档删，否则会删掉并发 Job 已写好的向量
            // 清理失败不能阻断 markFailed，否则文档会永远停在 PARSING，只能等补偿任务超时兜底
            try {
                cleanupPartialWrites(inserted);
            } catch (Exception cleanupError) {
                log.warn("[knowledge] 索引失败后清理部分写入异常 docId={} cleanupError={}",
                        docId, reason(cleanupError), cleanupError);
            }
            markFailed(docId, stage, reason(e));
            log.warn("[knowledge] 文档索引失败 docId={} stage={} reason={}", docId, stage, reason(e));
        }
    }

    /**
     * 乐观抢占：只有 UPLOADED / FAILED 的文档能起跑。
     * <p>更新行数为 0 说明有别的 Job 正在跑（或状态已被改），直接放弃，
     * 否则两个 Job 会抢同一批 chunk_ord，撞唯一索引 uq_chunk_doc_ord_active。
     */
    private boolean claimForIndexing(Long docId) {
        int updated = documentMapper.update(null, new UpdateWrapper<KnowledgeDocumentEntity>()
                .eq("id", docId)
                .isNull("deleted_at")
                .in("status", List.of("UPLOADED", "FAILED"))
                .set("status", "PARSING")
                // 从 FAILED 重跑时一并清掉上次的失败原因与阶段，否则 index-status 仍显示旧失败信息
                .set("failed_reason", null)
                .set("error_stage", null)
                .set("updated_at", LocalDateTime.now()));
        return updated > 0;
    }

    /**
     * 失败清理：先删向量再软删 chunk（顺序不能反，否则会残留孤儿向量）。
     *
     * <p>两步各自兜底：任一步失败只记 warn，互不影响，也不能阻断 markFailed，
     * 否则文档会卡在 PARSING/EMBEDDING，只能等补偿任务超时兜底。
     */
    private void cleanupPartialWrites(List<KnowledgeChunkEntity> inserted) {
        if (inserted == null || inserted.isEmpty()) {
            return;
        }
        List<Long> chunkIds = inserted.stream().map(KnowledgeChunkEntity::getId).toList();
        try {
            chunkVectorMapper.physicalDeleteByChunkIds(chunkIds);
        } catch (Exception e) {
            log.warn("[knowledge] 失败清理：删除向量异常 chunkIds={} error={}", chunkIds, reason(e), e);
        }
        try {
            chunkMapper.softDeleteByChunkIds(chunkIds);
        } catch (Exception e) {
            log.warn("[knowledge] 失败清理：软删切片异常 chunkIds={} error={}", chunkIds, reason(e), e);
        }
    }

    /** 插入切片并把已落库的行回填到 inserted（中途失败时调用方据此精确清理） */
    private void insertChunks(KnowledgeDocumentEntity doc, List<ChunkResult> chunks,
                              List<KnowledgeChunkEntity> inserted, ParseConfig parseConfig) {
        LocalDateTime now = LocalDateTime.now();
        int ord = 0;
        long totalChars = 0L;
        for (ChunkResult chunk : chunks) {
            String content = chunk.content();
            KnowledgeChunkEntity row = new KnowledgeChunkEntity();
            row.setKbId(doc.getKbId());
            row.setDocumentId(doc.getId());
            row.setChunkOrd(ord++);
            row.setContent(content);
            // 🔴 向量输入文本与正文分开存：正文保持人读的样子（表格就是表格），
            //    embed_content 是给向量看的（表格已改写成行描述）
            row.setEmbedContent(embedContentBuilder.build(
                    content, parseConfig, doc.getOriginalName(),
                    ChunkConfig.fromMap(doc.getChunkConfig())));
            row.setCharCount(content.length());
            row.setTokenCount(0);
            row.setEnabled(Boolean.TRUE);
            // 页码只有 PDF 才有（其它格式恒为 null）
            row.setPageStart(chunk.pageStart());
            row.setPageEnd(chunk.pageEnd());
            row.setCreatedAt(now);
            row.setUpdatedAt(now);
            chunkMapper.insert(row);
            inserted.add(row);
            totalChars += content.length();
        }
        documentMapper.update(null, new UpdateWrapper<KnowledgeDocumentEntity>()
                .eq("id", doc.getId())
                .isNull("deleted_at")
                .set("total_chunks", inserted.size())
                .set("total_chars", totalChars)
                .set("updated_at", now));
    }

    private void writeVectors(List<KnowledgeChunkEntity> rows, List<float[]> vectors) {
        for (int i = 0; i < rows.size(); i++) {
            float[] vector = vectors.get(i);
            // dim 取向量实际长度：冻结维度来自模型目录，实际长度来自上游返回，
            // 二者不一致时 embedder 已先抛 44003，这里不会写入脏数据
            chunkVectorMapper.insertIgnore(rows.get(i).getId(), vector.length,
                    VectorLiteral.of(vector));
        }
    }

    /** 向量输入文本：embed_content 优先，为空回退 content */
    private String embedText(KnowledgeChunkEntity row) {
        String embedContent = row.getEmbedContent();
        return (embedContent == null || embedContent.isBlank()) ? row.getContent() : embedContent;
    }

    /**
     * 推进状态；返回 false 表示文档已被软删（更新行数为 0），调用方必须就此中止本次运行。
     *
     * <p>🔴 状态推进必须是「读-改-写」之外的原子条件更新：更新行数为 0 就说明
     * 文档在本次运行期间被删了，继续往下写切片只会留下孤儿行。
     */
    private boolean updateStatus(Long docId, String status, String failedReason, String errorStage) {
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
        return documentMapper.update(null, wrapper) > 0;
    }

    /** 文档仍在（存在且未软删） */
    private boolean isAlive(Long docId) {
        KnowledgeDocumentEntity doc = documentMapper.selectById(docId);
        return doc != null && doc.getDeletedAt() == null;
    }

    /** 文档仍是期望状态（用于确认本次运行没有被补偿任务或并发改动打断） */
    private boolean isStatus(Long docId, String expected) {
        KnowledgeDocumentEntity doc = documentMapper.selectById(docId);
        return doc != null && doc.getDeletedAt() == null && expected.equals(doc.getStatus());
    }

    /**
     * 清洗统计转成一条 warning：让用户能解释「内容为什么比原文少」。
     * 没有任何删除/改动时返回空串，避免给干净文档塞噪声。
     */
    private static String cleanSummary(DocumentCleaner.CleanResult cleaned) {
        List<String> parts = new ArrayList<>();
        if (cleaned.normalizedBlocks() > 0) {
            parts.add("规范化 " + cleaned.normalizedBlocks() + " 块");
        }
        if (cleaned.removedPageNumbers() > 0) {
            parts.add("去页码 " + cleaned.removedPageNumbers() + " 行");
        }
        if (cleaned.removedDuplicates() > 0) {
            parts.add("去重复块 " + cleaned.removedDuplicates() + " 个");
        }
        if (cleaned.removedHeaders() > 0) {
            parts.add("去页眉页脚 " + cleaned.removedHeaders() + " 行");
        }
        return parts.isEmpty() ? "" : "清洗：" + String.join("，", parts);
    }

    private void updateParsedStats(Long docId, ParsedDocument parsed, long parsedChars) {
        documentMapper.update(null, new UpdateWrapper<KnowledgeDocumentEntity>()
                .eq("id", docId)
                .isNull("deleted_at")
                .set("page_count", parsed.pageCount())
                .set("parsed_chars", parsedChars)
                // 解析策略/耗时/警告是「运行事实」：前端据此解释「为什么这篇效果差」，
                // 也便于统计「多少文档走了 OCR/降级」。非 PDF 时 strategy 为 null，照写即可。
                .set("parse_strategy", parsed.strategy())
                .set("parse_ms", parsed.parseMs())
                .set("parse_warnings", joinWarnings(parsed.warnings()))
                .set("updated_at", LocalDateTime.now()));
    }

    /**
     * 警告落库：一行一条，限长避免异常信息撑爆 TEXT。
     * <p>空列表写 null 而不是 ""，这样「没有警告」和「警告为空字符串」在查询时不会混淆。
     */
    private static String joinWarnings(java.util.List<String> warnings) {
        if (warnings == null || warnings.isEmpty()) {
            return null;
        }
        String joined = String.join("\n", warnings);
        return joined.length() > 2000 ? joined.substring(0, 2000) : joined;
    }

    /**
     * 置 READY：只认「本次运行留下的 EMBEDDING 状态」。
     *
     * <p>🔴 不能用 {@code status != READY} 判断：补偿任务把在途文档判成 FAILED 之后，
     * 这个 Job 跑完仍会把状态翻回 READY，失败原因被抹掉。CAS 到 EMBEDDING 才说明
     * 「这次运行还活着」。返回 false 表示状态已被别人改过，调用方要撤掉本次写入。
     */
    private boolean markReady(Long docId, Long kbId) {
        int updated = documentMapper.update(null, new UpdateWrapper<KnowledgeDocumentEntity>()
                .eq("id", docId)
                .isNull("deleted_at")
                .eq("status", "EMBEDDING")
                .set("status", "READY")
                .set("failed_reason", null)
                .set("error_stage", null)
                .set("updated_at", LocalDateTime.now()));
        if (updated > 0) {
            // document_count 只在文档真正转 READY 时 +1（原子 UPDATE，禁止读改写）
            knowledgeBaseMapper.incrementDocumentCount(kbId);
            return true;
        }
        return false;
    }

    /** 置 FAILED：只覆盖在途状态，不动 READY，也不覆盖补偿任务已经写下的失败原因 */
    private void markFailed(Long docId, String stage, String reason) {
        documentMapper.update(null, new UpdateWrapper<KnowledgeDocumentEntity>()
                .eq("id", docId)
                .isNull("deleted_at")
                .in("status", List.of("PARSING", "CHUNKING", "EMBEDDING"))
                .set("status", "FAILED")
                .set("failed_reason", reason)
                .set("error_stage", stage)
                // 失败后本次写入的切片已被软删，计数必须一并归零，
                // 否则 index-status 会显示 totalChunks=N 而实际有效切片为 0
                .set("total_chunks", 0)
                .set("total_chars", 0L)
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