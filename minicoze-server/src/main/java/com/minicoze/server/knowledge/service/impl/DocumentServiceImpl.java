package com.minicoze.server.knowledge.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.knowledge.chunk.ChunkConfig;
import com.minicoze.server.knowledge.chunk.ChunkConfigResolver;
import com.minicoze.server.knowledge.dto.ChunkConfigDTO;
import com.minicoze.server.knowledge.dto.ParseConfigDTO;
import com.minicoze.server.knowledge.dto.RegisterDocDTO;
import com.minicoze.server.knowledge.entity.KnowledgeBaseEntity;
import com.minicoze.server.knowledge.entity.KnowledgeDocumentEntity;
import com.minicoze.server.knowledge.mapper.AgentKbBindingReadMapper;
import com.minicoze.server.knowledge.mapper.ChunkVectorMapper;
import com.minicoze.server.knowledge.mapper.KnowledgeBaseMapper;
import com.minicoze.server.knowledge.mapper.KnowledgeChunkMapper;
import com.minicoze.server.knowledge.mapper.KnowledgeDocumentMapper;
import com.minicoze.server.knowledge.parser.ParseConfig;
import com.minicoze.server.knowledge.service.DocumentService;
import com.minicoze.server.knowledge.service.ParseConfigResolver;
import com.minicoze.server.knowledge.vo.BatchResultVO;
import com.minicoze.server.knowledge.vo.ChunkConfigVO;
import com.minicoze.server.knowledge.vo.DocImpactVO;
import com.minicoze.server.knowledge.vo.DocVO;
import com.minicoze.server.knowledge.vo.IndexStatusVO;
import com.minicoze.server.knowledge.vo.PageVO;
import com.minicoze.server.knowledge.vo.ParseConfigVO;
import com.minicoze.server.security.CurrentUserHolder;
import com.minicoze.server.knowledge.vo.RegisterDocResultVO;
import com.minicoze.server.knowledge.support.Ids;
import com.minicoze.server.common.document.FileSignatureValidator;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 文档登记与管理实现。 */
@Service
public class DocumentServiceImpl implements DocumentService {

    private static final Logger log = LoggerFactory.getLogger(DocumentServiceImpl.class);

    /** 可登记的格式：pdf/md/txt/doc/docx 都有对应解析器（docx=POI XWPF，doc=POI HWPF） */
    private static final Set<String> ALLOWED_TYPES = Set.of("pdf", "md", "txt", "doc", "docx");
    private static final Set<String> STATUSES = Set.of(
            "UPLOADED", "PARSING", "CHUNKING", "EMBEDDING", "READY", "FAILED");

    /**
     * 「解析中」筛选对应的 4 个中间态。
     *
     * 前端筛选项「解析中」是 4 个状态的合集，后端原先只支持单状态等值匹配，
     * 下推就会报「status 非法」；留在前端本地过滤又只能过滤当前页（总数与页码都错）。
     */
    private static final Set<String> PROCESSING_STATUSES = Set.of(
            "UPLOADED", "PARSING", "CHUNKING", "EMBEDDING");

    /** 筛选入参里的「解析中」组名（不是真实状态值） */
    private static final String STATUS_GROUP_PROCESSING = "PROCESSING";

    private final KnowledgeDocumentMapper documentMapper;
    private final KnowledgeChunkMapper chunkMapper;
    private final ChunkVectorMapper chunkVectorMapper;
    private final KnowledgeBaseMapper knowledgeBaseMapper;
    private final AgentKbBindingReadMapper agentKbBindingReadMapper;
    private final DocumentIndexJob documentIndexJob;
    private final FileFetcher fileFetcher;
    private final ChunkConfigResolver chunkConfigResolver;
    private final ParseConfigResolver parseConfigResolver;

    public DocumentServiceImpl(KnowledgeDocumentMapper documentMapper,
                               KnowledgeChunkMapper chunkMapper,
                               ChunkVectorMapper chunkVectorMapper,
                               KnowledgeBaseMapper knowledgeBaseMapper,
                               AgentKbBindingReadMapper agentKbBindingReadMapper,
                               DocumentIndexJob documentIndexJob,
                               FileFetcher fileFetcher,
                               ChunkConfigResolver chunkConfigResolver,
                               ParseConfigResolver parseConfigResolver) {
        this.documentMapper = documentMapper;
        this.chunkMapper = chunkMapper;
        this.chunkVectorMapper = chunkVectorMapper;
        this.knowledgeBaseMapper = knowledgeBaseMapper;
        this.agentKbBindingReadMapper = agentKbBindingReadMapper;
        this.documentIndexJob = documentIndexJob;
        this.fileFetcher = fileFetcher;
        this.chunkConfigResolver = chunkConfigResolver;
        this.parseConfigResolver = parseConfigResolver;
    }

    @Override
    public RegisterDocResultVO register(Long kbId, RegisterDocDTO dto) {
        KnowledgeBaseEntity kb = requireActiveKb(kbId);
        String fileType = extension(dto.fileName());
        if (!ALLOWED_TYPES.contains(fileType)) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "不支持的文件类型（仅 pdf/md/txt/doc/docx）：" + fileType);
        }
        // 切片配置：请求 > 库级默认 > 全局默认。解析出的实际生效值会作为快照写进文档行，
        // 以后重解析默认沿用它（库级默认改了也不会静默换掉存量文档的切法）。
        ChunkConfig requestedConfig = parseChunkConfig(dto.chunkConfig());
        ChunkConfig effectiveConfig = chunkConfigResolver.resolveForRegister(requestedConfig, kb.getChunkConfig());
        // 解析配置：请求 > 库级默认 > 全关。同样落快照 ——
        // 库级默认改了不能静默换掉存量文档的清洗方式。
        ParseConfig effectiveParseConfig = parseConfigResolver.resolveForRegister(
                toParseConfig(dto.parseConfig()), kb.getParseConfig());
        Long fileAssetId = Ids.parse(dto.fileId(), "fileId");

        // 同库同 file_hash 幂等：先算内容摘要（file_hash=sha256），命中直接回原 docId（44005）
        byte[] bytes = fileFetcher.fetch(dto.fileUrl());
        // 登记时就地校验魔数：内容与扩展名不符直接 400，不落库、不产生垃圾文档
        FileSignatureValidator.validate(bytes, fileType);
        String fileHash = sha256(bytes);
        KnowledgeDocumentEntity duplicated = documentMapper.findActiveByKbAndHash(kbId, fileHash);
        if (duplicated != null) {
            log.warn("[knowledge] 重复文件，幂等返回原 docId kbId={} docId={}",
                    kbId, duplicated.getId());
            return new RegisterDocResultVO(toVO(duplicated), true);
        }

        KnowledgeDocumentEntity entity = new KnowledgeDocumentEntity();
        entity.setKbId(kb.getId());
        entity.setFileAssetId(fileAssetId);
        entity.setFileUrl(dto.fileUrl());
        entity.setOriginalName(dto.fileName());
        entity.setFileType(fileType);
        entity.setFileSize((long) bytes.length);
        entity.setStatus("UPLOADED");
        entity.setFileHash(fileHash);
        entity.setChunkConfig(effectiveConfig.toMap());
        entity.setParseConfig(effectiveParseConfig.toMap());
        entity.setPageCount(0);
        entity.setParsedChars(0L);
        entity.setTotalChunks(0);
        entity.setTotalChars(0L);
        entity.setCreatedBy(CurrentUserHolder.requireUserId());
        entity.setCreatedAt(LocalDateTime.now());
        entity.setUpdatedAt(LocalDateTime.now());
        try {
            documentMapper.insert(entity);
        } catch (DuplicateKeyException e) {
            // 并发登记同文件：DB 唯一索引 uq_doc_kb_hash_active 兜底。
            // 回原 docId，与串行去重路径同一语义（控制器翻成 code=44005）。
            KnowledgeDocumentEntity concurrent = documentMapper.findActiveByKbAndHash(kbId, fileHash);
            if (concurrent != null) {
                log.warn("[knowledge] 并发登记同文件，幂等返回原 docId kbId={} docId={}",
                        kbId, concurrent.getId(), e);
                return new RegisterDocResultVO(toVO(concurrent), true);
            }
            throw e;
        }

        documentIndexJob.runAsync(entity.getId());
        log.info("[knowledge] 文档登记 docId={} kbId={} type={} bytes={}",
                entity.getId(), kb.getId(), fileType, bytes.length);
        return new RegisterDocResultVO(toVO(entity), false);
    }

    @Override
    public PageVO<DocVO> list(Long kbId, int page, int pageSize, String status, String keyword) {
        requireActiveKb(kbId);
        int safePage = Pages.checkPage(page);
        int safePageSize = Pages.checkPageSize(pageSize);
        LambdaQueryWrapper<KnowledgeDocumentEntity> wrapper = new LambdaQueryWrapper<KnowledgeDocumentEntity>()
                .eq(KnowledgeDocumentEntity::getKbId, kbId)
                .isNull(KnowledgeDocumentEntity::getDeletedAt)
                .orderByDesc(KnowledgeDocumentEntity::getCreatedAt)
                .orderByDesc(KnowledgeDocumentEntity::getId);
        if (status != null && !status.isBlank()) {
            String normalized = status.trim().toUpperCase();
            if (STATUS_GROUP_PROCESSING.equals(normalized)) {
                wrapper.in(KnowledgeDocumentEntity::getStatus, PROCESSING_STATUSES);
            } else {
                if (!STATUSES.contains(normalized)) {
                    throw new BusinessException(ErrorCode.PARAM_INVALID, "status 非法：" + status);
                }
                wrapper.eq(KnowledgeDocumentEntity::getStatus, normalized);
            }
        }
        // 关键词过滤必须下推服务端：前端本地过滤只能过滤当前页，
        // 条数与页数都会失真（搜索框在页面上看起来“搜到了 3 条”，实际库里可能有 300 条）
        if (keyword != null && !keyword.isBlank()) {
            wrapper.like(KnowledgeDocumentEntity::getOriginalName, keyword.trim());
        }
        Page<KnowledgeDocumentEntity> result = documentMapper.selectPage(
                new Page<>(safePage, safePageSize), wrapper);
        List<DocVO> list = result.getRecords().stream().map(this::toVO).toList();
        return new PageVO<>(result.getTotal(), result.getCurrent(), result.getSize(), list);
    }

    @Override
    public IndexStatusVO indexStatus(Long docId) {
        return toIndexStatus(requireVisibleDocument(docId));
    }

    @Override
    @Transactional
    public void delete(Long docId) {
        // 先取当前用户再查文档：未登录先拿 401，不泄露文档存在性
        Long owner = currentOwner();
        KnowledgeDocumentEntity doc = documentMapper.selectById(docId);
        if (doc == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "文档不存在");
        }
        if (owner != null && !isKbVisible(doc.getKbId(), owner)) {
            // 他人库里的文档一律 40400，不区分「不存在」与「别人的」
            throw new BusinessException(ErrorCode.NOT_FOUND, "文档不存在");
        }
        if (doc.getDeletedAt() != null) {
            return; // 幂等
        }
        Long userId = owner;
        documentMapper.softDeleteById(docId, userId);
        chunkMapper.softDeleteByDocument(docId);
        chunkVectorMapper.physicalDeleteByDocument(docId);
        // document_count 只统计 READY 文档，因此只有 READY 的删除才 -1（floor 0 由 SQL 保证）
        if ("READY".equals(doc.getStatus())) {
            knowledgeBaseMapper.decrementDocumentCount(doc.getKbId());
        }
    }

    @Override
    public IndexStatusVO reparse(Long docId, boolean confirmOverwrite, ChunkConfigDTO chunkConfigDto,
                                  ParseConfigDTO parseConfigDto) {
        prepareReparse(docId, confirmOverwrite, chunkConfigDto, parseConfigDto);
        documentIndexJob.runAsync(docId);
        return indexStatus(docId);
    }

    @Override
    public IndexStatusVO reparseSync(Long docId, boolean confirmOverwrite, ChunkConfigDTO chunkConfigDto) {
        prepareReparse(docId, confirmOverwrite, chunkConfigDto, null);
        // 同步跑完再返回：库级重建要在一次调用里拿到每个文档的成败
        documentIndexJob.run(docId);
        return indexStatus(docId);
    }

    /**
     * 重解析的前置处理：校验 + 删向量/切片 + 写配置快照 + 状态回 UPLOADED。
     *
     * 异步与同步两条路共用这一段：前置处理只写状态不跑 Job，两者行为必须完全一致，
     * 否则「单条重解析」与「库级重建」会走出两套不同的切法。
     */
    private void prepareReparse(Long docId, boolean confirmOverwrite, ChunkConfigDTO chunkConfigDto,
                                 ParseConfigDTO parseConfigDto) {
        KnowledgeDocumentEntity doc = requireVisibleDocument(docId);
        String status = doc.getStatus();
        if (!"FAILED".equals(status) && !"READY".equals(status)) {
            // PARSING/CHUNKING/EMBEDDING 是 Job 在途的状态：此时手工插入会撞唯一索引
            // （uq_chunk_doc_ord），不能放行
            throw new BusinessException(ErrorCode.DOCUMENT_STATUS_ILLEGAL,
                    "仅 FAILED 或 READY 状态的文档可重解析，当前：" + status);
        }
        if ("READY".equals(status) && !confirmOverwrite) {
            // READY 文档的切片可能被人手工编辑过：重建 = 物理删掉全部切片，
            // 手工编辑会无声消失。所以必须由调用方显式确认，不替用户做这个决定
            throw new BusinessException(ErrorCode.DOCUMENT_STATUS_ILLEGAL,
                    "重建索引会覆盖手工编辑过的切片，请显式传 confirmOverwrite=true");
        }
        // 切片配置：请求 > 文档快照 > 库级默认 > 全局默认。
        // 不传配置时沿用原快照 —— 改了库级默认也不会把存量文档的切法静默换掉。
        ChunkConfig requestedConfig = parseChunkConfig(chunkConfigDto);
        KnowledgeBaseEntity kb = knowledgeBaseMapper.selectById(doc.getKbId());
        ChunkConfig effectiveConfig = chunkConfigResolver.resolveForReparse(
                requestedConfig, doc.getChunkConfig(), kb == null ? null : kb.getChunkConfig());
        // 解析配置：请求 > 文档快照 > 库级默认 > 全关。
        // 不传配置时沿用原快照 —— 改了库级默认也不能把存量文档的清洗方式静默换掉。
        ParseConfig effectiveParseConfig = parseConfigResolver.resolveForReparse(
                toParseConfig(parseConfigDto), doc.getParseConfig(),
                kb == null ? null : kb.getParseConfig());
        // 🔴 刻意不用 @Transactional：本方法最后要投递 @Async Job；事务内投递会导致
        // Job 在提交前就读到旧状态（甚至把 Job 新插入的 chunk 一并删掉）。
        // 这里每条语句顺序提交：删向量 → 删 chunk → 状态回 UPLOADED → 投递 Job，
        // Job 永远读到一致的已提交状态。
        chunkVectorMapper.physicalDeleteByDocument(docId);
        chunkMapper.physicalDeleteByDocument(docId);
        // chunk_config 是 JSONB 列：用实体更新（走 @TableField 的 typeHandler），
        // 用 UpdateWrapper.set 传 Map 会被当成 varchar 塞进去，PG 报类型错。
        KnowledgeDocumentEntity patch = new KnowledgeDocumentEntity();
        patch.setChunkConfig(effectiveConfig.toMap());
        patch.setParseConfig(effectiveParseConfig.toMap());
        documentMapper.update(patch, new UpdateWrapper<KnowledgeDocumentEntity>()
                .eq("id", docId)
                .isNull("deleted_at")
                .set("status", "UPLOADED")
                .set("failed_reason", null)
                .set("error_stage", null)
                .set("total_chunks", 0)
                .set("total_chars", 0L)
                .set("page_count", 0)
                .set("parsed_chars", 0L)
                .set("updated_at", LocalDateTime.now()));
    }

    /**
     * 2.10 删除影响预览。
     *
     * <p>只读查询，不改变任何状态。前端用它填充删除确认弹窗：
     * 「将删除文档《x》，同时移除 N 个切片与 N 个向量」。
     *
     * <p>归属校验走 {@link #requireVisibleDocument}，与删除端点同一口径。
     */
    @Override
    public DocImpactVO impact(Long docId) {
        KnowledgeDocumentEntity doc = requireVisibleDocument(docId);
        KnowledgeBaseEntity kb = knowledgeBaseMapper.selectById(doc.getKbId());
        long chunkCount = chunkMapper.countActiveByDocument(docId);
        long vectorCount = chunkVectorMapper.countByDocument(docId);
        long boundAgents = agentKbBindingReadMapper.countEnabledByKb(doc.getKbId());
        return new DocImpactVO(
                Ids.str(doc.getId()),
                doc.getOriginalName(),
                Ids.str(doc.getKbId()),
                kb == null ? null : kb.getName(),
                (int) Math.min(chunkCount, Integer.MAX_VALUE),
                (int) Math.min(vectorCount, Integer.MAX_VALUE),
                (int) Math.min(boundAgents, Integer.MAX_VALUE),
                doc.getStatus(),
                doc.getFailedReason() != null && !doc.getFailedReason().isBlank());
    }

    /**
     * 2.11 批量删除文档。
     *
     * <p>逐条独立处理，单条失败不影响其余；每条内部复用 {@link #delete} 的软删链路
     * （文档软删 + 切片软删 + 向量物理删 + READY 文档计数 -1）。
     *
     * <p>🔴 刻意不用 {@code @Transactional}：这里要逐条独立提交，
     * 否则一条异常会回滚全部；且每条都可能抛业务异常，需要被捕获成单项结果。
     */
    @Override
    public BatchResultVO batchDelete(Long kbId, List<String> documentIds) {
        List<Long> ids = requireAllInKb(kbId, documentIds);
        List<BatchResultVO.BatchItemVO> items = new ArrayList<>(ids.size());
        int succeeded = 0;
        for (Long docId : ids) {
            try {
                delete(docId);
                items.add(new BatchResultVO.BatchItemVO(Ids.str(docId), true, null, "已删除"));
                succeeded++;
            } catch (BusinessException e) {
                items.add(new BatchResultVO.BatchItemVO(
                        Ids.str(docId), false, e.getCode(), e.getMessage()));
            }
        }
        return new BatchResultVO(ids.size(), succeeded, ids.size() - succeeded, items);
    }

    /**
     * 2.11 批量重新解析（FAILED 与 READY 文档）。
     *
     * 逐条复用 {@link #reparse}。同样**不用** {@code @Transactional}：
     * {@code reparse} 最后要投递 @Async Job，事务内投递会让 Job 读到旧状态。
     *
     * 覆盖 READY 文档需要显式确认（{@code confirmOverwrite}），
     * 否则 READY 文档逐条失败 44002 —— 批量不会把整批拖死，
     * 但也不会替用户决定覆盖。
     */
    @Override
    public BatchResultVO batchReparse(Long kbId, List<String> documentIds, boolean confirmOverwrite,
                                       ChunkConfigDTO chunkConfigDto, ParseConfigDTO parseConfigDto) {
        List<Long> ids = requireAllInKb(kbId, documentIds);
        List<BatchResultVO.BatchItemVO> items = new ArrayList<>(ids.size());
        int succeeded = 0;
        for (Long docId : ids) {
            try {
                reparse(docId, confirmOverwrite, chunkConfigDto, parseConfigDto);
                items.add(new BatchResultVO.BatchItemVO(Ids.str(docId), true, null, "已提交重新解析"));
                succeeded++;
            } catch (BusinessException e) {
                items.add(new BatchResultVO.BatchItemVO(
                        Ids.str(docId), false, e.getCode(), e.getMessage()));
            }
        }
        return new BatchResultVO(ids.size(), succeeded, ids.size() - succeeded, items);
    }

    /**
     * 校验所有文档 ID 属于该知识库且当前用户可见。
     *
     * <p>混入他人或不属于本库的 docId 时**整体**抛 40400，而不是逐条报错 ——
     * 逐条报错等于用返回结果探测他人资源是否存在。
     */
    private List<Long> requireAllInKb(Long kbId, List<String> documentIds) {
        requireActiveKb(kbId);
        List<Long> ids = new ArrayList<>();
        for (String raw : documentIds) {
            ids.add(Ids.parse(raw, "documentId"));
        }
        // 去重且保持入参顺序
        List<Long> distinct = ids.stream().distinct().toList();
        if (distinct.isEmpty()) {
            return distinct;
        }
        List<KnowledgeDocumentEntity> rows = documentMapper.selectList(
                new LambdaQueryWrapper<KnowledgeDocumentEntity>()
                        .in(KnowledgeDocumentEntity::getId, distinct)
                        .eq(KnowledgeDocumentEntity::getKbId, kbId)
                        .isNull(KnowledgeDocumentEntity::getDeletedAt));
        if (rows.size() != distinct.size()) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "部分文档不存在或不属于该知识库");
        }
        return distinct;
    }

    @Override
    @Transactional
    public void softDeleteByKb(Long kbId) {
        Long userId = CurrentUserHolder.requireUserId();
        documentMapper.softDeleteByKb(kbId, userId);
        chunkMapper.softDeleteByKb(kbId);
        chunkVectorMapper.physicalDeleteByKb(kbId);
    }

    /** 知识库存在、ACTIVE、未软删，且（用户通道）属于当前用户；否则 44001 */
    private KnowledgeBaseEntity requireActiveKb(Long kbId) {
        // 取当前用户提到查库之前：未登录请求先拿到 401，再谈库是否存在，
        // 否则「存在/不存在」会通过 401 与 44001 的差别反泄露库的存在性
        Long owner = currentOwner();
        KnowledgeBaseEntity kb = kbId == null ? null : knowledgeBaseMapper.selectById(kbId);
        if (kb == null || kb.getDeletedAt() != null || !"ACTIVE".equals(kb.getStatus())) {
            throw new BusinessException(ErrorCode.KNOWLEDGE_BASE_NOT_FOUND, "知识库不存在");
        }
        if (owner != null && !owner.equals(kb.getCreatedBy())) {
            // 不区分「不存在」与「别人的」，避免泄露他人库的存在性
            throw new BusinessException(ErrorCode.KNOWLEDGE_BASE_NOT_FOUND, "知识库不存在");
        }
        return kb;
    }

    /**
     * 文档可见：文档存在、未软删，且（用户通道）其所属知识库属于当前用户。
     *
     * <p>库不可见 ⇔ 文档不可见：对外一律 40400，不区分「不存在」与「别人的」。
     * 内部服务通道豁免归属这一步（内部身份没有 userId），但仍要求文档存在。
     */
    private KnowledgeDocumentEntity requireVisibleDocument(Long docId) {
        Long owner = currentOwner();
        KnowledgeDocumentEntity doc = docId == null ? null : documentMapper.selectById(docId);
        if (doc == null || doc.getDeletedAt() != null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "文档不存在");
        }
        if (owner != null && !isKbVisible(doc.getKbId(), owner)) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "文档不存在");
        }
        return doc;
    }

    /**
     * 库可见：存在、未软删且属于该用户。
     *
     * <p>不要求 status='ACTIVE'：归属与 ACTIVE 是两件事。用户停用自己的库之后，
     * 库里的文档仍需能查、能删，否则文档永远删不掉。「停用的库不可再登记新文档」
     * 由 {@link #requireActiveKb} 单独把关。
     */
    private boolean isKbVisible(Long kbId, Long owner) {
        KnowledgeBaseEntity kb = kbId == null ? null : knowledgeBaseMapper.selectById(kbId);
        return kb != null && kb.getDeletedAt() == null && owner.equals(kb.getCreatedBy());
    }

    /** 内部服务通道豁免归属过滤（内部身份没有 userId）；用户通道按 created_by 过滤 */
    private boolean ownerEnforced() {
        return !InternalCaller.isInternalService();
    }

    /** 当前用户通道的归属用户 id；内部服务通道返回 null（不校验归属） */
    private Long currentOwner() {
        return ownerEnforced() ? CurrentUserHolder.requireUserId() : null;
    }

    private IndexStatusVO toIndexStatus(KnowledgeDocumentEntity doc) {
        long embedded = chunkVectorMapper.countByDocument(doc.getId());
        IndexStatusVO.ProgressVO progress = new IndexStatusVO.ProgressVO(
                doc.getStatus(), doc.getTotalChunks(), embedded);
        return new IndexStatusVO(
                Ids.str(doc.getId()),
                doc.getStatus(),
                doc.getFailedReason(),
                doc.getErrorStage(),
                progress,
                doc.getTotalChunks(),
                doc.getTotalChars(),
                doc.getPageCount(),
                doc.getParsedChars(),
                doc.getParseStrategy(),
                doc.getParseMs(),
                doc.getParseWarnings());
    }

    private DocVO toVO(KnowledgeDocumentEntity entity) {
        return new DocVO(
                Ids.str(entity.getId()),
                Ids.str(entity.getKbId()),
                entity.getOriginalName(),
                entity.getFileType(),
                entity.getFileSize(),
                entity.getStatus(),
                entity.getStatus(),
                entity.getFailedReason(),
                entity.getErrorStage(),
                entity.getPageCount(),
                entity.getParsedChars(),
                entity.getTotalChunks(),
                entity.getTotalChars(),
                toChunkConfigVO(entity.getChunkConfig()),
                toParseConfigVO(entity.getParseConfig()),
                entity.getCreatedAt(),
                entity.getUpdatedAt());
    }

    /**
     * 文档上的解析配置快照 → 视图。
     *
     * <p>与切片快照同一道理：用户改了库级默认后，要能看到存量文档实际用的是哪套解析方式。
     */
    private ParseConfigVO toParseConfigVO(Map<String, Object> raw) {
        if (raw == null || raw.isEmpty()) {
            return null;
        }
        ParseConfig config = ParseConfig.fromMap(raw);
        if (config == null) {
            return null;
        }
        return new ParseConfigVO(config.removeHeaderFooter(), config.removePageNumbers(),
                config.removeDuplicateBlocks(), config.tableDualVersion(), config.contextEnhancement(),
                config.cloudOcr(), config.cloudVlm(), config.vlmModelConfigId());
    }

    /**
     * 文档上的切片配置快照 → 视图。
     *
     * <p>快照是「这份文档当时是按什么切的」的事实，页面要能看到它，
     * 否则用户改了库级默认后无法判断存量文档到底按哪种切法。
     */
    private ChunkConfigVO toChunkConfigVO(Map<String, Object> raw) {
        if (raw == null || raw.isEmpty()) {
            return null;
        }
        ChunkConfig config = ChunkConfig.fromMap(raw);
        if (config == null) {
            return null;
        }
        return new ChunkConfigVO(config.strategy(), config.chunkSize(), config.overlap(),
                config.boundary().name().toLowerCase(java.util.Locale.ROOT));
    }

    private String extension(String fileName) {
        if (fileName == null) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "fileName 不能为空");
        }
        int dot = fileName.lastIndexOf('.');
        if (dot < 0 || dot == fileName.length() - 1) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "fileName 缺少扩展名");
        }
        return fileName.substring(dot + 1).toLowerCase();
    }

    /**
     * 解析请求里的切片配置。
     *
     * <p>返回 null = 「本次不指定」，交给优先级链（库级默认 / 文档快照）决定；
     * 非 null = 已按档位约束校验过的最终配置，非法参数在这里就报 40000。
     */
    private ChunkConfig parseChunkConfig(ChunkConfigDTO config) {
        if (config == null) {
            return null;
        }
        boolean allBlank = config.strategy() == null
                && config.chunkSize() == null
                && config.overlap() == null
                && config.boundary() == null;
        if (allBlank) {
            return null;
        }
        return ChunkConfig.resolve(config.strategy(), config.chunkSize(), config.overlap(), config.boundary());
    }

    /**
     * 解析请求里的解析配置。
     *
     * <p>返回 null = 「本次不指定」，交给优先级链（文档快照 / 库级默认）决定。
     * 全 null 的请求体等同于不传 —— 与切片配置同一口径。
     */
    private ParseConfig toParseConfig(ParseConfigDTO config) {
        if (config == null) {
            return null;
        }
        boolean allBlank = config.removeHeaderFooter() == null
                && config.removePageNumbers() == null
                && config.removeDuplicateBlocks() == null
                && config.tableDualVersion() == null
                && config.contextEnhancement() == null
                && config.cloudOcr() == null
                && config.cloudVlm() == null
                && config.vlmModelConfigId() == null;
        if (allBlank) {
            return null;
        }
        return new ParseConfig(
                Boolean.TRUE.equals(config.removeHeaderFooter()),
                Boolean.TRUE.equals(config.removePageNumbers()),
                Boolean.TRUE.equals(config.removeDuplicateBlocks()),
                Boolean.TRUE.equals(config.tableDualVersion()),
                Boolean.TRUE.equals(config.contextEnhancement()),
                Boolean.TRUE.equals(config.cloudOcr()),
                Boolean.TRUE.equals(config.cloudVlm()), config.vlmModelConfigId());
    }

    private String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("JDK 缺少 SHA-256", e);
        }
    }
}