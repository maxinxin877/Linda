package com.minicoze.server.knowledge.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.knowledge.dto.ChunkConfigDTO;
import com.minicoze.server.knowledge.entity.KnowledgeBaseEntity;
import com.minicoze.server.knowledge.entity.KnowledgeDocumentEntity;
import com.minicoze.server.knowledge.mapper.ChunkVectorMapper;
import com.minicoze.server.knowledge.mapper.KnowledgeDocumentMapper;
import com.minicoze.server.knowledge.service.DocumentService;
import com.minicoze.server.knowledge.service.Embedder;
import com.minicoze.server.knowledge.service.KnowledgeBaseService;
import com.minicoze.server.knowledge.service.ReindexService;
import com.minicoze.server.knowledge.support.Ids;
import com.minicoze.server.knowledge.support.VectorLiteral;
import com.minicoze.server.knowledge.vo.IndexStatusVO;
import com.minicoze.server.knowledge.vo.ReindexResultVO;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 库级重建索引（reindex）。
 *
 * 两个互不干涉的动作，取决于有没有传 {@code chunkConfig}：
 *
 * - 不传 chunkConfig = 重建向量：切片内容一个字都不动，只重算向量。
 *   适用场景：换了 embedding 模型、向量维度改了、上次索引写了一半。
 * - 传了 chunkConfig = 重切：按新策略重新切分，走的是与正常入库
 *   完全相同的解析/切片/向量化链路（{@link DocumentIndexJob}），不重写索引逻辑。
 *
 * 为什么库级默认永远不覆盖文档快照：文档的切片配置是登记/重解析时写下的快照，
 * 存量文档的切法是用户当时选定的结果。库级默认后来改了，若重建时拿库级默认去重切，
 * 等于静默把一批文档从 markdown 档换成 default 档 —— 正是快照语义要防的事。
 *
 * 同步执行：返回时每个文档已是终态（READY / FAILED），调用方拿到的是真结果而不是
 * 「已提交」。代价是大库会占住请求线程，容量口径见 F2 批次。
 */
@Service
public class ReindexServiceImpl implements ReindexService {

    private static final Logger log = LoggerFactory.getLogger(ReindexServiceImpl.class);

    /** 索引在途的文档状态：此时不能重切（Job 正在写同一批 chunk_ord） */
    private static final Set<String> IN_FLIGHT_STATUS = Set.of("PARSING", "CHUNKING", "EMBEDDING");

    private final KnowledgeBaseService knowledgeBaseService;
    private final DocumentService documentService;
    private final KnowledgeDocumentMapper documentMapper;
    private final ChunkVectorMapper chunkVectorMapper;
    private final EmbedderResolver embedderResolver;

    public ReindexServiceImpl(KnowledgeBaseService knowledgeBaseService,
                              DocumentService documentService,
                              KnowledgeDocumentMapper documentMapper,
                              ChunkVectorMapper chunkVectorMapper,
                              EmbedderResolver embedderResolver) {
        this.knowledgeBaseService = knowledgeBaseService;
        this.documentService = documentService;
        this.documentMapper = documentMapper;
        this.chunkVectorMapper = chunkVectorMapper;
        this.embedderResolver = embedderResolver;
    }

    @Override
    public ReindexResultVO reindex(Long kbId, boolean force, ChunkConfigDTO chunkConfig,
                                    boolean confirmOverwrite) {
        long start = System.currentTimeMillis();
        // 归属校验：他人库一律 44001，且先于任何写操作
        KnowledgeBaseEntity kb = knowledgeBaseService.requireOwnedByCurrentUser(kbId);
        List<KnowledgeDocumentEntity> docs = listDocuments(kbId);

        Counter counter = new Counter();
        if (chunkConfig != null) {
            rechunk(docs, chunkConfig, confirmOverwrite, counter);
        } else {
            rebuildVectors(kb, docs, force, counter);
        }
        log.info("[knowledge] 库级重建索引完成 kbId={} force={} 重切={} processed={} skipped={} failed={} costMs={}",
                kbId, force, chunkConfig != null, counter.processed, counter.skipped,
                counter.failed, System.currentTimeMillis() - start);
        return new ReindexResultVO(kbId, counter.processed, counter.processedChunks,
                counter.skipped, counter.failed, List.copyOf(counter.failedDocIds),
                List.copyOf(counter.issues), System.currentTimeMillis() - start);
    }

    /**
     * 重切路径：按新策略重新切分并重建向量。
     *
     * 逐文档独立处理：某个文档失败（文件拉不到、解析失败、embedding 报错）不影响其它文档。
     *
     * {@code force} 在这条路径上没有额外动作：重切必然重写该文档的全部向量，
     * 预先把全库向量删掉只会让失败的文档连旧向量都丢掉 —— 从「能用」变成「搜不到」。
     */
    private void rechunk(List<KnowledgeDocumentEntity> docs,
                         ChunkConfigDTO chunkConfig, boolean confirmOverwrite, Counter counter) {
        for (KnowledgeDocumentEntity doc : docs) {
            String status = doc.getStatus();
            if (IN_FLIGHT_STATUS.contains(status)) {
                counter.skip(doc.getId(), "索引在途（状态 " + status + "），本次跳过");
                continue;
            }
            if (!"READY".equals(status) && !"FAILED".equals(status)) {
                counter.skip(doc.getId(), "文档状态 " + status + "，尚未生成有效索引，本次跳过");
                continue;
            }
            if ("READY".equals(status) && !confirmOverwrite) {
                // 判定口径与单文档 reparse 一致：READY 的切片可能被人手工编辑过，
                // 重建会无声覆盖，所以必须由调用方显式确认。
                // 逐条失败而不是整批拒绝：同一库里 FAILED 文档不需要确认，不该被连坐。
                counter.fail(doc.getId(), ErrorCode.DOCUMENT_STATUS_ILLEGAL.getCode(),
                        "重建索引会覆盖手工编辑过的切片，请显式传 confirmOverwrite=true");
                continue;
            }
            try {
                IndexStatusVO result = documentService.reparseSync(doc.getId(), confirmOverwrite, chunkConfig);
                if ("READY".equals(result.status())) {
                    counter.processed++;
                    counter.processedChunks += result.totalChunks() == null ? 0 : result.totalChunks();
                } else {
                    counter.fail(doc.getId(), null,
                            "重建未成功（状态 " + result.status() + "）"
                                    + (result.failedReason() == null ? "" : "：" + result.failedReason()));
                }
            } catch (BusinessException e) {
                counter.fail(doc.getId(), e.getCode(), e.getMessage());
            } catch (Exception e) {
                counter.fail(doc.getId(), null, reason(e));
            }
        }
    }

    /**
     * 重建向量路径：切片内容不动，只重算向量。
     *
     * {@code force=false}：只处理缺向量或维度与库不符的切片（增量修复）。
     * {@code force=true}：先物理删除该库全部向量，再逐文档重建（全量换血）。
     */
    private void rebuildVectors(KnowledgeBaseEntity kb, List<KnowledgeDocumentEntity> docs,
                                boolean force, Counter counter) {
        Integer dim = kb.getEmbeddingDim();
        if (dim == null || !EmbeddingDims.INDEXED_DIMS.contains(dim)) {
            // 维度不在白名单 = 该库没有对应的 ANN 索引，重建出来的向量只能顺序扫描。
            // 这种中间态宁可不建：跳过并说清楚原因，比建出一个「看着成功、检索慢十倍」的库好。
            counter.issue(null, "KB", ErrorCode.VECTOR_DIM_MISMATCH.getCode(),
                    "库向量维度 " + dim + " 不在已建 ANN 索引的档位 " + EmbeddingDims.INDEXED_DIMS
                            + "，本次不重建");
            counter.skipped += docs.size();
            return;
        }
        Embedder embedder = embedderResolver.resolve(kb);
        if (force) {
            int deleted = chunkVectorMapper.physicalDeleteByKb(kb.getId());
            log.info("[knowledge] 库级重建：已清空向量 kbId={} deleted={}", kb.getId(), deleted);
        }
        for (KnowledgeDocumentEntity doc : docs) {
            if (!"READY".equals(doc.getStatus())) {
                // 只有 READY 的文档参与检索，其它状态没有有效切片可算
                counter.skip(doc.getId(), "文档状态 " + doc.getStatus() + "，无有效切片，本次跳过");
                continue;
            }
            List<ChunkVectorMapper.ChunkVectorStateRow> rows =
                    chunkVectorMapper.listChunkVectorStates(kb.getId(), doc.getId());
            List<ChunkVectorMapper.ChunkVectorStateRow> targets = new ArrayList<>(rows.size());
            for (ChunkVectorMapper.ChunkVectorStateRow row : rows) {
                if (force || row.getVectorDim() == null || !row.getVectorDim().equals(dim)) {
                    targets.add(row);
                }
            }
            if (targets.isEmpty()) {
                counter.skip(doc.getId(), "切片向量齐全，无需重建");
                continue;
            }
            try {
                List<String> texts = new ArrayList<>(targets.size());
                for (ChunkVectorMapper.ChunkVectorStateRow row : targets) {
                    texts.add(embedText(row));
                }
                List<float[]> vectors = embedder.embed(kb.getEmbeddingModelId(), dim, texts);
                if (vectors.size() != targets.size()) {
                    throw new BusinessException(ErrorCode.UPSTREAM_ERROR,
                            "Embedding 返回条数与切片数不一致");
                }
                for (int i = 0; i < targets.size(); i++) {
                    float[] vector = vectors.get(i);
                    // upsert 而不是 insertIgnore：维度不符的旧向量必须被替换掉，
                    // 否则库里同时留着两种维度的向量，检索侧按维度过滤会把旧向量悄悄藏起来
                    chunkVectorMapper.upsert(targets.get(i).getChunkId(), vector.length,
                            VectorLiteral.of(vector));
                }
                counter.processed++;
                counter.processedChunks += targets.size();
            } catch (BusinessException e) {
                counter.fail(doc.getId(), e.getCode(), e.getMessage());
            } catch (Exception e) {
                counter.fail(doc.getId(), null, reason(e));
            }
        }
    }

    /** 库内未软删文档，按 id 升序（顺序稳定，重建结果可复现） */
    private List<KnowledgeDocumentEntity> listDocuments(Long kbId) {
        return documentMapper.selectList(new LambdaQueryWrapper<KnowledgeDocumentEntity>()
                .eq(KnowledgeDocumentEntity::getKbId, kbId)
                .isNull(KnowledgeDocumentEntity::getDeletedAt)
                .orderByAsc(KnowledgeDocumentEntity::getId));
    }

    /** 向量输入文本：embed_content 优先（表格双版本 / 上下文增强的产物），为空回退 content */
    private String embedText(ChunkVectorMapper.ChunkVectorStateRow row) {
        String embedContent = row.getEmbedContent();
        if (embedContent != null && !embedContent.isBlank()) {
            return embedContent;
        }
        return row.getContent() == null ? "" : row.getContent();
    }

    /** 异常原因脱敏：只留业务文案，不带向量内容与 Key，并限长 */
    private String reason(Exception e) {
        String message = e.getMessage();
        if (message == null || message.isBlank()) {
            message = e.getClass().getSimpleName();
        }
        return message.length() > 500 ? message.substring(0, 500) : message;
    }

    /** 逐文档计数与问题清单 */
    private static final class Counter {
        private int processed;
        private int processedChunks;
        private int skipped;
        private int failed;
        private final List<String> failedDocIds = new ArrayList<>();
        private final List<ReindexResultVO.IssueVO> issues = new ArrayList<>();

        void skip(Long docId, String reason) {
            skipped++;
            issues.add(new ReindexResultVO.IssueVO(Ids.str(docId), "SKIP", null, reason));
        }

        void fail(Long docId, Integer code, String reason) {
            failed++;
            failedDocIds.add(Ids.str(docId));
            issues.add(new ReindexResultVO.IssueVO(Ids.str(docId), "FAIL", code, reason));
        }

        void issue(String docId, String stage, Integer code, String reason) {
            issues.add(new ReindexResultVO.IssueVO(docId, stage, code, reason));
        }
    }
}
