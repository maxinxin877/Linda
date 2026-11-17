package com.minicoze.server.knowledge.service.impl;

import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.knowledge.chunk.ChunkConfig;
import com.minicoze.server.knowledge.chunk.EmbedContentBuilder;
import com.minicoze.server.knowledge.dto.CreateChunkDTO;
import com.minicoze.server.knowledge.dto.UpdateChunkDTO;
import com.minicoze.server.knowledge.entity.KnowledgeBaseEntity;
import com.minicoze.server.knowledge.entity.KnowledgeChunkEntity;
import com.minicoze.server.knowledge.entity.KnowledgeDocumentEntity;
import com.minicoze.server.knowledge.mapper.ChunkVectorMapper;
import com.minicoze.server.knowledge.mapper.KnowledgeBaseMapper;
import com.minicoze.server.knowledge.mapper.KnowledgeChunkMapper;
import com.minicoze.server.knowledge.mapper.KnowledgeDocumentMapper;
import com.minicoze.server.knowledge.parser.ParseConfig;
import com.minicoze.server.knowledge.service.ChunkWriteService;
import com.minicoze.server.knowledge.service.Embedder;
import com.minicoze.server.knowledge.support.Ids;
import com.minicoze.server.knowledge.vo.ChunkVO;
import com.minicoze.server.security.CurrentUserHolder;
import java.time.LocalDateTime;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 切片写实现（新增 / 编辑 / 删除 / 启停）。
 *
 * <p>🔴 三条硬约束，全部在本类落实：
 * <ol>
 *   <li><b>写切片行与写向量行必须同事务</b>：向量缺失 → 检索 join 不上 → 该切片静默不命中；
 *       向量残留而切片没了 → 孤儿向量，占用 HNSW 索引空间。</li>
 *   <li><b>编辑内容后必须重算向量</b>：维度必须等于知识库冻结的 {@code embedding_dim}
 *       （建库时定死），否则 {@code cv.dim = #{dim}} 过滤会把这条切片直接滤掉 ——
 *       表现是「内容改了但检索永远不命中」，最难查的一类静默故障。</li>
 *   <li><b>维度校验</b>由 Embedder 完成（返回长度 ≠ 冻结维度 → 44003），本类不再重复校验。</li>
 * </ol>
 *
 * <p>向量化（网络调用）刻意放在事务<b>之外</b>：Embedding 可能耗时数秒，
 * 放在事务里会长时间占着数据库连接。事务只包「写切片 + 写向量 + 回写文档统计」三步，
 * 保证它们要么全成、要么全不成。
 */
@Service
public class ChunkWriteServiceImpl implements ChunkWriteService {

    private static final Logger log = LoggerFactory.getLogger(ChunkWriteServiceImpl.class);

    private static final String STATUS_ACTIVE = "ACTIVE";
    private static final String STATUS_READY = "READY";

    /** 并发新增撞唯一索引时的重试次数 */
    private static final int MAX_ORD_RETRY = 3;

    private final KnowledgeChunkMapper chunkMapper;
    private final ChunkVectorMapper chunkVectorMapper;
    private final KnowledgeDocumentMapper documentMapper;
    private final KnowledgeBaseMapper knowledgeBaseMapper;
    private final EmbedderResolver embedderResolver;
    private final EmbedContentBuilder embedContentBuilder;
    private final TransactionTemplate writeTransaction;

    public ChunkWriteServiceImpl(KnowledgeChunkMapper chunkMapper,
                                 ChunkVectorMapper chunkVectorMapper,
                                 KnowledgeDocumentMapper documentMapper,
                                 KnowledgeBaseMapper knowledgeBaseMapper,
                                 EmbedderResolver embedderResolver,
                                 PlatformTransactionManager transactionManager,
                                 EmbedContentBuilder embedContentBuilder) {
        this.chunkMapper = chunkMapper;
        this.chunkVectorMapper = chunkVectorMapper;
        this.documentMapper = documentMapper;
        this.knowledgeBaseMapper = knowledgeBaseMapper;
        this.embedderResolver = embedderResolver;
        this.writeTransaction = new TransactionTemplate(transactionManager);
        this.embedContentBuilder = embedContentBuilder;
    }

    @Override
    public ChunkVO create(Long docId, CreateChunkDTO dto) {
        KnowledgeDocumentEntity doc = requireWritableDocument(docId);
        KnowledgeBaseEntity kb = requireVisibleKb(doc.getKbId());
        String content = dto.content().trim();
        boolean enabled = dto.enabled() == null || dto.enabled();

        // 🔴 手工新增的切片也要算向量输入文本：开了表格双版本/上下文增强时，
        //    向量输入与正文不同，向量必须按 embed_content 算，不能按正文算
        String embedContent = buildEmbedContent(doc, content);

        // 向量化在事务外：Embedding 是网络调用，别占着数据库连接
        float[] vector = embed(kb, embedContent == null ? content : embedContent);

        Long chunkId = null;
        for (int attempt = 1; attempt <= MAX_ORD_RETRY; attempt++) {
            int ord = chunkMapper.maxChunkOrd(docId) + 1;
            KnowledgeChunkEntity row = new KnowledgeChunkEntity();
            row.setKbId(kb.getId());
            row.setDocumentId(docId);
            row.setChunkOrd(ord);
            row.setContent(content);
            row.setEmbedContent(embedContent);
            row.setCharCount(content.length());
            row.setTokenCount(0);
            row.setEnabled(enabled);
            row.setCreatedAt(LocalDateTime.now());
            row.setUpdatedAt(LocalDateTime.now());
            final int ordUsed = ord;
            try {
                chunkId = writeTransaction.execute(status -> {
                    chunkMapper.insert(row);
                    // 🔴 同事务：切片行 + 向量行
                    chunkVectorMapper.insertIgnore(row.getId(), kb.getEmbeddingDim(), toVectorLiteral(vector));
                    refreshDocumentStats(docId);
                    return row.getId();
                });
                break;
            } catch (DuplicateKeyException e) {
                // 并发新增撞了 uq_chunk_doc_ord_active：重算序号再试
                log.warn("[knowledge] 新增切片序号冲突，重试 attempt={} docId={} ord={}",
                        attempt, docId, ordUsed);
                if (attempt == MAX_ORD_RETRY) {
                    throw new BusinessException(ErrorCode.PARAM_INVALID,
                            "切片新增冲突，请重试");
                }
            }
        }
        if (chunkId == null) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "切片新增冲突，请重试");
        }
        return new ChunkVO(Ids.str(chunkId), chunkMapper.selectById(chunkId).getChunkOrd(),
                content, embedContent, content.length(), null, null, enabled);
    }

    @Override
    public ChunkVO update(Long chunkId, UpdateChunkDTO dto) {
        KnowledgeChunkEntity chunk = requireWritableChunk(chunkId);
        KnowledgeDocumentEntity doc = requireWritableDocument(chunk.getDocumentId());
        KnowledgeBaseEntity kb = requireVisibleKb(doc.getKbId());
        String content = dto.content().trim();

        // 🔴 内容变了 → 向量必须跟着重算，否则检索仍按旧向量算分（改了不生效）。
        //    🔴 同时要重算 embed_content：开了表格双版本/上下文增强时，
        //    正文改了但 embed_content 留着旧值 → 向量算的仍是旧语义，
        //    表现是「界面上的内容改了，检索却按改之前的内容命中」——本轮最容易埋的静默故障。
        String embedContent = buildEmbedContent(doc, content);
        float[] vector = embed(kb, embedContent == null ? content : embedContent);

        writeTransaction.executeWithoutResult(status -> {
            chunkMapper.update(null, new UpdateWrapper<KnowledgeChunkEntity>()
                    .eq("id", chunkId)
                    .isNull("deleted_at")
                    .set("content", content)
                    // embed_content 置空 = 「与正文相同」，回退语义与存量行一致
                    .set("embed_content", embedContent)
                    .set("char_count", content.length())
                    .set("updated_at", LocalDateTime.now()));
            // upsert 覆盖旧向量：insertIgnore 的 ON CONFLICT DO NOTHING 会留下旧向量
            chunkVectorMapper.upsert(chunkId, kb.getEmbeddingDim(), toVectorLiteral(vector));
            refreshDocumentStats(chunk.getDocumentId());
        });
        return new ChunkVO(Ids.str(chunkId), chunk.getChunkOrd(), content, embedContent,
                content.length(), null, null, chunk.getEnabled());
    }

    @Override
    public void delete(Long chunkId) {
        KnowledgeChunkEntity chunk = requireWritableChunk(chunkId);
        Long docId = chunk.getDocumentId();
        writeTransaction.executeWithoutResult(status -> {
            // 软删切片 + 物理删向量：向量必须删，否则成孤儿（切片 join 不上但仍占索引空间）
            chunkMapper.softDeleteById(chunkId);
            chunkVectorMapper.physicalDeleteByChunkId(chunkId);
            refreshDocumentStats(docId);
        });
        log.info("[knowledge] 切片已删除 docId={} chunkId={}", docId, chunkId);
    }

    @Override
    public ChunkVO setEnabled(Long chunkId, boolean enabled) {
        KnowledgeChunkEntity chunk = requireWritableChunk(chunkId);
        writeTransaction.executeWithoutResult(status -> chunkMapper.update(null,
                new UpdateWrapper<KnowledgeChunkEntity>()
                        .eq("id", chunkId)
                        .isNull("deleted_at")
                        .set("enabled", enabled)
                        .set("updated_at", LocalDateTime.now())));
        return new ChunkVO(Ids.str(chunkId), chunk.getChunkOrd(), chunk.getContent(),
                chunk.getEmbedContent(), chunk.getCharCount(), chunk.getPageStart(),
                chunk.getPageEnd(), enabled);
    }

    // ===== 内部方法 =====

    /**
     * 算切片的向量输入文本。
     *
     * <p>🔴 解析配置取**文档快照**（{@code knowledge_document.parse_config}）：
     * 与索引时同一来源，避免手工编辑与自动索引算出两套 embed_content
     * （两套不一致 = 内容看着一样、向量语义不同）。
     *
     * @return 向量输入文本；与正文无差别时返回 null（落库即 NULL，回退 content）
     */
    private String buildEmbedContent(KnowledgeDocumentEntity doc, String content) {
        ParseConfig parseConfig = ParseConfig.fromMap(doc.getParseConfig());
        return embedContentBuilder.build(content, parseConfig, doc.getOriginalName(),
                ChunkConfig.fromMap(doc.getChunkConfig()));
    }

    /**
     * 向量化：维度必须等于知识库冻结值（建库时定死）。
     *
     * <p>维度不对时 {@code cv.dim = #{dim}} 过滤会把这条切片直接滤掉，
     * 表现为「改了内容但检索永远不命中」——所以维度必须由 Embedder 强校验（44003）。
     */
    private float[] embed(KnowledgeBaseEntity kb, String content) {
        Integer dim = kb.getEmbeddingDim();
        if (dim == null || dim <= 0) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "知识库未冻结 Embedding 维度，无法向量化，请重建知识库");
        }
        Embedder embedder = embedderResolver.resolve(kb);
        List<float[]> vectors = embedder.embed(kb.getEmbeddingModelId(), dim, List.of(content));
        if (vectors == null || vectors.isEmpty() || vectors.get(0) == null) {
            throw new BusinessException(ErrorCode.UPSTREAM_ERROR, "Embedding 未返回向量");
        }
        float[] vector = vectors.get(0);
        if (vector.length != dim) {
            throw new BusinessException(ErrorCode.VECTOR_DIM_MISMATCH,
                    "embedding dim mismatch: expect " + dim + " got " + vector.length);
        }
        return vector;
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

    /** 回写文档的切片数 / 字符数（手工增删改后前端列表要立刻对得上） */
    private void refreshDocumentStats(Long docId) {
        documentMapper.update(null, new UpdateWrapper<KnowledgeDocumentEntity>()
                .eq("id", docId)
                .isNull("deleted_at")
                .set("total_chunks", chunkMapper.countActiveByDocument(docId))
                .set("total_chars", chunkMapper.sumActiveCharsByDocument(docId))
                .set("updated_at", LocalDateTime.now()));
    }

    /**
     * 可写文档：存在、未软删、库属于当前用户，且状态为 READY。
     *
     * <p>🔴 只允许 READY 文档手工改切片：
     * <ul>
     *   <li>索引在途（PARSING/CHUNKING/EMBEDDING）时 Job 正在写同一批切片，
     *       手工插入会撞唯一索引、也可能被 Job 的失败清理误删；</li>
     *   <li>FAILED 文档的切片已被清理，手工切片没有意义（应该走 reparse 重跑）。</li>
     * </ul>
     */
    private KnowledgeDocumentEntity requireWritableDocument(Long docId) {
        Long owner = currentOwner();
        KnowledgeDocumentEntity doc = docId == null ? null : documentMapper.selectById(docId);
        if (doc == null || doc.getDeletedAt() != null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "文档不存在");
        }
        KnowledgeBaseEntity kb = requireVisibleKb(doc.getKbId());
        if (owner != null && !owner.equals(kb.getCreatedBy())) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "文档不存在");
        }
        if (!STATUS_READY.equals(doc.getStatus())) {
            throw new BusinessException(ErrorCode.DOCUMENT_STATUS_ILLEGAL,
                    "仅索引完成（READY）的文档可编辑切片，当前状态：" + doc.getStatus());
        }
        return doc;
    }

    /** 可写切片：存在、未软删 */
    private KnowledgeChunkEntity requireWritableChunk(Long chunkId) {
        KnowledgeChunkEntity chunk = chunkId == null ? null : chunkMapper.selectById(chunkId);
        if (chunk == null || chunk.getDeletedAt() != null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "切片不存在");
        }
        return chunk;
    }

    /** 库可见：存在、未软删、ACTIVE */
    private KnowledgeBaseEntity requireVisibleKb(Long kbId) {
        KnowledgeBaseEntity kb = kbId == null ? null : knowledgeBaseMapper.selectById(kbId);
        if (kb == null || kb.getDeletedAt() != null || !STATUS_ACTIVE.equals(kb.getStatus())) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "文档不存在");
        }
        return kb;
    }

    /** 内部服务通道豁免归属；用户通道按 created_by 过滤 */
    private Long currentOwner() {
        return InternalCaller.isInternalService() ? null : CurrentUserHolder.requireUserId();
    }
}
