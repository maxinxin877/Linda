package com.minicoze.server.knowledge.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.knowledge.chunk.ChunkConfig;
import com.minicoze.server.knowledge.entity.KnowledgeBaseEntity;
import com.minicoze.server.knowledge.parser.ParseConfig;
import com.minicoze.server.knowledge.mapper.KbStatsMapper;
import com.minicoze.server.knowledge.mapper.KnowledgeBaseMapper;
import com.minicoze.server.knowledge.service.DocumentService;
import com.minicoze.server.knowledge.service.KnowledgeBaseService;
import com.minicoze.server.knowledge.service.ModelCatalogClient;
import com.minicoze.server.knowledge.vo.ChunkConfigVO;
import com.minicoze.server.knowledge.vo.KbStatsVO;
import com.minicoze.server.knowledge.vo.KbVO;
import com.minicoze.server.knowledge.vo.PageVO;
import com.minicoze.server.knowledge.vo.ParseConfigVO;
import com.minicoze.server.knowledge.support.Ids;
import com.minicoze.server.knowledge.support.KbConfigValidator;
import com.minicoze.server.knowledge.support.RetrieveDefaults;
import com.minicoze.server.security.CurrentUserHolder;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 知识库头 CRUD 实现。 */
@Service
public class KnowledgeBaseServiceImpl implements KnowledgeBaseService {

    private static final String STATUS_ACTIVE = "ACTIVE";
    private static final String STATUS_DISABLED = "DISABLED";

    /** 列表接口可用的 status 过滤值（复用上方两个常量，不重复定义字面量） */
    private static final Set<String> KB_STATUSES = Set.of(STATUS_ACTIVE, STATUS_DISABLED);

    /** 列表接口可用的排序字段 */
    private static final Set<String> SORT_FIELDS = Set.of("created_at", "updated_at", "name");

    /** 库名唯一索引名（V1.1__kb_tables.sql）：只有撞它才映射成 44004 */
    private static final String NAME_UNIQUE_INDEX = "uq_kb_name_active";

    private static final Logger log = LoggerFactory.getLogger(KnowledgeBaseServiceImpl.class);

    private final KnowledgeBaseMapper knowledgeBaseMapper;
    private final KbStatsMapper kbStatsMapper;
    private final ModelCatalogClient modelCatalogClient;
    private final DocumentService documentService;
    private final ObjectProvider<EnvEmbedder> envEmbedderProvider;

    /** 全局默认最小相似度：与检索侧同一份配置，算生效值时不能各写一个 0.35 */
    @org.springframework.beans.factory.annotation.Value(
            "${minicoze.knowledge.retrieve.default-min-score:0.35}")
    private double defaultMinScore;

    /** 全局默认单文档命中上限：与检索侧同一份配置（E2 回滚开关：0 = 关限额） */
    @org.springframework.beans.factory.annotation.Value(
            "${minicoze.knowledge.retrieve.per-doc-limit:2}")
    private int perDocLimitDefault;

    public KnowledgeBaseServiceImpl(KnowledgeBaseMapper knowledgeBaseMapper,
                                    KbStatsMapper kbStatsMapper,
                                    ModelCatalogClient modelCatalogClient,
                                    DocumentService documentService,
                                    ObjectProvider<EnvEmbedder> envEmbedderProvider) {
        this.knowledgeBaseMapper = knowledgeBaseMapper;
        this.kbStatsMapper = kbStatsMapper;
        this.modelCatalogClient = modelCatalogClient;
        this.documentService = documentService;
        this.envEmbedderProvider = envEmbedderProvider;
    }

    @Override
    public KbVO create(com.minicoze.server.knowledge.dto.CreateKbDTO dto) {
        String name = dto.name() == null ? "" : dto.name().trim();
        if (name.isEmpty()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "name 不能为空");
        }
        if (knowledgeBaseMapper.countActiveByName(name, null) > 0) {
            throw new BusinessException(ErrorCode.KNOWLEDGE_BASE_NAME_EXISTS, "库名已存在");
        }

        Long modelConfigId = Ids.parseOrNull(dto.embeddingModelId(), "embeddingModelId");
        String embeddingModel;
        int embeddingDim;
        if (modelConfigId == null) {
            // prod/test 无兜底；仅 local/dev 开了 allow-env-fallback 才允许 ENV 建库
            EnvEmbedder envEmbedder = envEmbedderProvider.getIfAvailable();
            if (envEmbedder == null || !envEmbedder.isEnabled()) {
                throw new BusinessException(ErrorCode.PARAM_INVALID, "embeddingModelId 必填");
            }
            embeddingModel = envEmbedder.modelName();
            embeddingDim = envEmbedder.dimensions();
        } else {
            // ⚠️ 必须带当前用户：平台视角（null）不过滤 created_by，
            //    任何人都能引用别人的模型建库。
            //    这里用 requireUserId() 而非 currentOwner()：建库本来就要写 created_by，
            //    末尾那句 requireUserId() 已经保证内部通道进不来；提前取一次用户，
            //    归属校验就不会因为「内部通道 → owner 为 null」而被跳过。
            ModelCatalogClient.EmbeddingModel model =
                    modelCatalogClient.requireEmbeddingModel(modelConfigId, CurrentUserHolder.requireUserId());
            embeddingModel = model.modelName();
            embeddingDim = model.embeddingDim() == null ? 0 : model.embeddingDim();
            // 用户可以选该模型支持的其它维度档位（上游支持可变 dimensions 时才放开）
            embeddingDim = KbConfigValidator.checkEmbeddingDim(
                    dto.embeddingDim(), model.embeddingDim(), model.embeddingDims());
        }
        // 维度区间校验：委托路径的 dim<=0 已由 requireEmbeddingModel 拦掉，
        // 这里补上界，并兜住 ENV 兜底路径（配置写错时同样不能建库）
        if (!EmbeddingDims.isValid(embeddingDim)) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "向量维度必须在 " + EmbeddingDims.MIN_DIM + ".." + EmbeddingDims.MAX_DIM
                            + " 之间，当前维度 " + embeddingDim);
        }

        KnowledgeBaseEntity entity = new KnowledgeBaseEntity();
        entity.setName(name);
        entity.setDescription(dto.description() == null ? "" : dto.description());
        entity.setEmbeddingModel(embeddingModel);
        entity.setEmbeddingDim(embeddingDim);
        entity.setEmbeddingModelId(modelConfigId);
        entity.setStatus(STATUS_ACTIVE);
        entity.setDocumentCount(0);
        // 库级检索参数：null = 继承全局默认，存量库行为不变
        entity.setDefaultTopK(KbConfigValidator.checkDefaultTopK(dto.defaultTopK()));
        Double threshold = KbConfigValidator.checkDefaultScoreThreshold(dto.defaultScoreThreshold());
        entity.setDefaultScoreThreshold(threshold == null ? null : BigDecimal.valueOf(threshold));
        // 图标：缺省用默认 emoji
        KbConfigValidator.Icon icon = KbConfigValidator.checkIcon(dto.iconType(), dto.iconValue());
        entity.setIconType(icon.type());
        entity.setIconValue(icon.value());
        // 混合检索权重：null = 继承全局默认 0（纯向量），存量库行为不变
        entity.setHybridAlpha(checkHybridAlpha(dto.hybridAlpha()));
        // 单文档命中上限：null = 继承全局默认（per-doc-limit，默认 2），存量库行为不变
        entity.setMaxHitsPerDocument(KbConfigValidator.checkMaxHitsPerDocument(dto.maxHitsPerDocument()));
        // 库级切分配置：不传 = 用全局默认档；校验规则与独立端点一致
        if (dto.chunkConfig() != null) {
            entity.setChunkConfig(com.minicoze.server.knowledge.chunk.ChunkConfig.resolve(
                    dto.chunkConfig().strategy(), dto.chunkConfig().chunkSize(),
                    dto.chunkConfig().overlap(), dto.chunkConfig().boundary()).toMap());
        }
        // 库级解析配置：不传 = 全关（与上线前一致）
        requireVisionModelWhenEnabled(dto.parseConfig());
        if (dto.parseConfig() != null) {
            entity.setParseConfig(new com.minicoze.server.knowledge.parser.ParseConfig(
                    Boolean.TRUE.equals(dto.parseConfig().removeHeaderFooter()),
                    Boolean.TRUE.equals(dto.parseConfig().removePageNumbers()),
                    Boolean.TRUE.equals(dto.parseConfig().removeDuplicateBlocks()),
                    Boolean.TRUE.equals(dto.parseConfig().tableDualVersion()),
                    Boolean.TRUE.equals(dto.parseConfig().contextEnhancement()),
                    Boolean.TRUE.equals(dto.parseConfig().cloudOcr()),
                    Boolean.TRUE.equals(dto.parseConfig().cloudVlm()), dto.parseConfig().vlmModelConfigId()).toMap());
        }
        entity.setCreatedBy(CurrentUserHolder.requireUserId());
        entity.setCreatedAt(LocalDateTime.now());
        entity.setUpdatedAt(LocalDateTime.now());
        try {
            knowledgeBaseMapper.insert(entity);
        } catch (DuplicateKeyException e) {
            // 并发建同名库：预检 countActiveByName 存在竞态窗口，DB 唯一索引兜底。
            // 只有撞「库名唯一索引」才映射成 44004；撞其它唯一约束说明是别的数据问题，
            // 一律原样抛出，不能把所有唯一冲突都伪装成「库名已存在」。
            if (!isNameUniqueViolation(e)) {
                log.warn("[knowledge] 建库撞非库名唯一约束，name={}", name, e);
                throw e;
            }
            log.warn("[knowledge] 建库撞库名唯一索引，转 44004 name={}", name, e);
            throw new BusinessException(ErrorCode.KNOWLEDGE_BASE_NAME_EXISTS, "库名已存在");
        }
        return toVO(entity);
    }

    /**
     * 判断唯一键冲突是否来自库名唯一索引。
     *
     * <p>PostgreSQL 的报错里带索引名（{@code detail: Key (lower(name))=(x) already exists}），
     * 但 Spring 的 {@code DuplicateKeyException} 消息里只有原始约束名，
     * 因此这里同时看 cause 的 message 和 SQLState 文本。
     */
    private boolean isNameUniqueViolation(DuplicateKeyException e) {
        Throwable cause = e.getMostSpecificCause();
        String causeMessage = cause == null || cause.getMessage() == null ? "" : cause.getMessage();
        String ownMessage = e.getMessage() == null ? "" : e.getMessage();
        return causeMessage.contains(NAME_UNIQUE_INDEX) || ownMessage.contains(NAME_UNIQUE_INDEX);
    }

    @Override
    public PageVO<KbVO> list(int page, int pageSize, String keyword, String status, String sort) {
        int safePage = Pages.checkPage(page);
        int safePageSize = Pages.checkPageSize(pageSize);
        // ⚠️ 这里不预设 orderBy：MyBatis-Plus 的 orderByXxx 是【追加】不是【替换】，
        // 预设后再按 sort 切换会变成复合排序（"ORDER BY created_at DESC, id DESC, name ASC"），
        // 结果永远按 created_at 排。排序统一由 applySort 决定。
        LambdaQueryWrapper<KnowledgeBaseEntity> wrapper = new LambdaQueryWrapper<KnowledgeBaseEntity>()
                .isNull(KnowledgeBaseEntity::getDeletedAt);
        Long owner = currentOwner();
        if (owner != null) {
            wrapper.eq(KnowledgeBaseEntity::getCreatedBy, owner);
        }
        if (keyword != null && !keyword.isBlank()) {
            // 契约：keyword 对 name 做大小写不敏感的模糊匹配（与 lower(name) 判重谓词一致）
            wrapper.apply("lower(name) LIKE lower({0})", "%" + keyword.trim() + "%");
        }
        if (status != null && !status.isBlank()) {
            // 与文档列表（DocumentServiceImpl.list）的 ?status= 过滤保持同一套语义
            String normalized = status.trim().toUpperCase();
            if (!KB_STATUSES.contains(normalized)) {
                throw new BusinessException(ErrorCode.PARAM_INVALID, "status 非法：" + status);
            }
            wrapper.eq(KnowledgeBaseEntity::getStatus, normalized);
        }
        applySort(wrapper, sort);
        Page<KnowledgeBaseEntity> result = knowledgeBaseMapper.selectPage(new Page<>(safePage, safePageSize), wrapper);
        List<KbVO> list = result.getRecords().stream().map(this::toVO).toList();
        return new PageVO<>(result.getTotal(), result.getCurrent(), result.getSize(), list);
    }

    /**
     * 排序。三个档位都带 id 作为稳定 tiebreaker —— 同值时按 id 排，
     * 否则翻页可能出现重复或遗漏（数据库对同值行的返回顺序不保证）。
     */
    private void applySort(LambdaQueryWrapper<KnowledgeBaseEntity> wrapper, String sort) {
        String sortField = (sort == null || sort.isBlank()) ? "created_at" : sort.trim().toLowerCase();
        if (!SORT_FIELDS.contains(sortField)) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "sort 非法：" + sort);
        }
        switch (sortField) {
            case "updated_at" -> wrapper.orderByDesc(KnowledgeBaseEntity::getUpdatedAt)
                    .orderByDesc(KnowledgeBaseEntity::getId);
            case "name" -> wrapper.orderByAsc(KnowledgeBaseEntity::getName)
                    .orderByDesc(KnowledgeBaseEntity::getId);
            default -> wrapper.orderByDesc(KnowledgeBaseEntity::getCreatedAt)
                    .orderByDesc(KnowledgeBaseEntity::getId);
        }
    }

    @Override
    public KbVO get(Long kbId) {
        return toVO(requireOwned(kbId));
    }

    /**
     * 2.7 知识库统计。
     *
     * <p>归属校验用 {@link #requireOwnedByCurrentUser}（不要求 ACTIVE）：
     * 停用不等于删除，用户仍应能看到自己库里的数据体量。
     *
     * <p>口径说明：{@code totalDocs} 是全部未软删文档数，
     * 与 {@code KbVO.documentCount}（只数 READY）不是一回事。
     */
    @Override
    public KbStatsVO stats(Long kbId) {
        requireOwnedByCurrentUser(kbId);
        KbStatsMapper.DocCountRow doc = kbStatsMapper.countDocs(kbId);
        KbStatsMapper.ChunkCountRow chunk = kbStatsMapper.countChunks(kbId);
        return new KbStatsVO(
                doc == null ? 0 : nullSafe(doc.getTotalDocs()),
                doc == null ? 0 : nullSafe(doc.getReadyDocs()),
                doc == null ? 0 : nullSafe(doc.getFailedDocs()),
                doc == null ? 0 : nullSafe(doc.getProcessingDocs()),
                chunk == null ? 0 : nullSafe(chunk.getTotalChunks()),
                chunk == null ? 0 : nullSafe(chunk.getEnabledChunks()),
                chunk == null ? 0 : nullSafe(chunk.getTotalChunkChars()),
                chunk == null ? 0 : nullSafe(chunk.getTotalVectors()),
                doc == null ? 0 : nullSafe(doc.getTotalParsedChars()));
    }

    private static int nullSafe(Integer v) {
        return v == null ? 0 : v;
    }

    @Override
    @Transactional
    public KbVO update(Long kbId, com.minicoze.server.knowledge.dto.UpdateKbDTO dto) {
        KnowledgeBaseEntity entity = requireOwned(kbId);
        if (dto.embeddingModelId() != null || dto.embeddingModel() != null || dto.embeddingDim() != null) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "不允许修改 embeddingModelId/embeddingModel/embeddingDim，换模只能整库重建");
        }
        String newName = dto.name() == null ? null : dto.name().trim();
        if (newName != null && newName.isEmpty()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "name 不能为空");
        }
        if (newName != null && !newName.equals(entity.getName())
                && knowledgeBaseMapper.countActiveByName(newName, kbId) > 0) {
            throw new BusinessException(ErrorCode.KNOWLEDGE_BASE_NAME_EXISTS, "库名已存在");
        }
        LambdaUpdateWrapper<KnowledgeBaseEntity> update = new LambdaUpdateWrapper<KnowledgeBaseEntity>()
                .eq(KnowledgeBaseEntity::getId, kbId)
                .set(KnowledgeBaseEntity::getUpdatedAt, LocalDateTime.now());
        if (newName != null) {
            update.set(KnowledgeBaseEntity::getName, newName);
            entity.setName(newName);
        }
        if (dto.description() != null) {
            update.set(KnowledgeBaseEntity::getDescription, dto.description());
            entity.setDescription(dto.description());
        }
        // 图标：type/value 都传才改；只传一个视为不完整，忽略（不猜）
        if (dto.iconType() != null && dto.iconValue() != null) {
            KbConfigValidator.Icon icon = KbConfigValidator.checkIcon(dto.iconType(), dto.iconValue());
            update.set(KnowledgeBaseEntity::getIconType, icon.type());
            update.set(KnowledgeBaseEntity::getIconValue, icon.value());
            entity.setIconType(icon.type());
            entity.setIconValue(icon.value());
        }
        knowledgeBaseMapper.update(null, update);
        return toVO(entity);
    }

    /**
     * 更新库级检索配置（topK / 阈值）。
     *
     * <p>两个字段都可空：null = 清空库级值，恢复继承全局默认。
     * 单独开端点是为了避开 {@link com.minicoze.server.knowledge.dto.UpdateKbDTO}
     * 里「null = 不改」的字段缺省语义。
     */
    @Override
    public KbVO updateRetrieveConfig(Long kbId,
                                      com.minicoze.server.knowledge.dto.UpdateKbRetrieveConfigDTO dto) {
        KnowledgeBaseEntity entity = requireOwned(kbId);
        Integer topK = KbConfigValidator.checkDefaultTopK(dto.topK());
        Double threshold = KbConfigValidator.checkDefaultScoreThreshold(dto.scoreThreshold());
        BigDecimal alpha = checkHybridAlpha(dto.hybridAlpha());
        Integer maxHits = KbConfigValidator.checkMaxHitsPerDocument(dto.maxHitsPerDocument());
        LambdaUpdateWrapper<KnowledgeBaseEntity> update = new LambdaUpdateWrapper<KnowledgeBaseEntity>()
                .eq(KnowledgeBaseEntity::getId, kbId)
                .set(KnowledgeBaseEntity::getDefaultTopK, topK)
                .set(KnowledgeBaseEntity::getDefaultScoreThreshold,
                        threshold == null ? null : BigDecimal.valueOf(threshold))
                .set(KnowledgeBaseEntity::getHybridAlpha, alpha)
                .set(KnowledgeBaseEntity::getMaxHitsPerDocument, maxHits)
                .set(KnowledgeBaseEntity::getUpdatedAt, LocalDateTime.now());
        knowledgeBaseMapper.update(null, update);
        entity.setDefaultTopK(topK);
        entity.setDefaultScoreThreshold(threshold == null ? null : BigDecimal.valueOf(threshold));
        entity.setHybridAlpha(alpha);
        entity.setMaxHitsPerDocument(maxHits);
        return toVO(entity);
    }

    /**
     * α 合法区间：0~1；越界 → 40000。
     *
     * <p>🔴 存两位小数：库里是 NUMERIC(3,2)，精度更高会存不进去。
     * 有效数字本身也会带来「库里是 0.33、页面上显示 0.33」这类对不上的噪音。
     */
    private BigDecimal checkHybridAlpha(Double alpha) {
        if (alpha == null) {
            return null;
        }
        if (alpha < 0.0D || alpha > 1.0D) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "hybridAlpha 必须为 0~1");
        }
        return BigDecimal.valueOf(alpha).setScale(2, java.math.RoundingMode.HALF_UP);
    }

    /**
     * 更新库级默认切片配置。
     *
     * <p>全空 = 清空库级默认（恢复继承全局默认档）。
     *
     * <p>🔴 chunk_config 是 JSONB 列：必须走实体更新（@TableField 上的 typeHandler），
     * 用 UpdateWrapper.set 传 Map 会被当成 varchar 塞进去，PG 报类型错。
     * 清空同理不能用 set(null)：MyBatis-Plus 默认不更新 null 字段，
     * 而且 Map 类型的 null 参数没有 jdbcType，PG 会当成 varchar。
     */
    @Override
    public KbVO updateChunkConfig(Long kbId, com.minicoze.server.knowledge.dto.ChunkConfigDTO dto) {
        KnowledgeBaseEntity entity = requireOwned(kbId);
        boolean clear = dto == null || (dto.strategy() == null && dto.chunkSize() == null
                && dto.overlap() == null && dto.boundary() == null);
        if (clear) {
            knowledgeBaseMapper.update(null, new LambdaUpdateWrapper<KnowledgeBaseEntity>()
                    .eq(KnowledgeBaseEntity::getId, kbId)
                    .setSql("chunk_config = NULL")
                    .set(KnowledgeBaseEntity::getUpdatedAt, LocalDateTime.now()));
            entity.setChunkConfig(null);
            return toVO(entity);
        }
        Map<String, Object> config = ChunkConfig.resolve(
                dto.strategy(), dto.chunkSize(), dto.overlap(), dto.boundary()).toMap();
        KnowledgeBaseEntity patch = new KnowledgeBaseEntity();
        patch.setChunkConfig(config);
        knowledgeBaseMapper.update(patch, new LambdaUpdateWrapper<KnowledgeBaseEntity>()
                .eq(KnowledgeBaseEntity::getId, kbId)
                .set(KnowledgeBaseEntity::getUpdatedAt, LocalDateTime.now()));
        entity.setChunkConfig(config);
        return toVO(entity);
    }

    /**
     * 更新库级解析配置。
     *
     * <p>🔴 写 JSONB 必须走**实体 patch**（{@code @TableField(typeHandler = JsonbTypeHandler.class)}）：
     * 用 {@code UpdateWrapper.set} 传 Map 会被当 varchar 写进 jsonb 列，PG 直接报错。
     * 清空要用 {@code setSql("parse_config = NULL")} —— {@code set(col, null)} 会被 MyBatis-Plus
     * 当成「不更新该字段」而静默跳过。
     */
    @Override
    @Transactional
    public KbVO updateParseConfig(Long kbId, com.minicoze.server.knowledge.dto.ParseConfigDTO dto) {
        KnowledgeBaseEntity entity = requireOwned(kbId);
        boolean clear = dto == null || (dto.removeHeaderFooter() == null && dto.removePageNumbers() == null
                && dto.removeDuplicateBlocks() == null && dto.tableDualVersion() == null
                && dto.contextEnhancement() == null
                && dto.cloudOcr() == null && dto.cloudVlm() == null
                && dto.vlmModelConfigId() == null);
        if (clear) {
            knowledgeBaseMapper.update(null, new LambdaUpdateWrapper<KnowledgeBaseEntity>()
                    .eq(KnowledgeBaseEntity::getId, kbId)
                    .setSql("parse_config = NULL")
                    .set(KnowledgeBaseEntity::getUpdatedAt, LocalDateTime.now()));
            entity.setParseConfig(null);
            return toVO(entity);
        }
        requireVisionModelWhenEnabled(dto);
        ParseConfig config = new ParseConfig(
                Boolean.TRUE.equals(dto.removeHeaderFooter()),
                Boolean.TRUE.equals(dto.removePageNumbers()),
                Boolean.TRUE.equals(dto.removeDuplicateBlocks()),
                Boolean.TRUE.equals(dto.tableDualVersion()),
                Boolean.TRUE.equals(dto.contextEnhancement()),
                Boolean.TRUE.equals(dto.cloudOcr()),
                Boolean.TRUE.equals(dto.cloudVlm()), dto.vlmModelConfigId());
        Map<String, Object> raw = config.toMap();
        KnowledgeBaseEntity patch = new KnowledgeBaseEntity();
        patch.setParseConfig(raw);
        knowledgeBaseMapper.update(patch, new LambdaUpdateWrapper<KnowledgeBaseEntity>()
                .eq(KnowledgeBaseEntity::getId, kbId)
                .set(KnowledgeBaseEntity::getUpdatedAt, LocalDateTime.now()));
        entity.setParseConfig(raw);
        return toVO(entity);
    }

    /**
     * 2.6 启用 / 停用知识库。
     *
     * <p>停用只是把 {@code status} 置为 DISABLED，库内文档/切片/向量原样保留：
     * 运行时检索要求 {@code kb.status = 'ACTIVE'}，停用后该库自然不再被召回，
     * 重新启用即可恢复，无需重建。
     *
     * <p>归属校验用 {@link #requireOwnedByCurrentUser}（不要求 ACTIVE）：
     * 若用 {@link #requireOwned}，停用后就没法再启用、也没法删除自己的库了。
     *
     * <p>幂等：已是目标状态则直接返回当前视图，不报错。
     */
    @Override
    @Transactional
    public KbVO updateStatus(Long kbId, com.minicoze.server.knowledge.dto.UpdateKbStatusDTO dto) {
        KnowledgeBaseEntity entity = requireOwnedByCurrentUser(kbId);
        String target = dto.status() == null ? null : dto.status().trim().toUpperCase();
        if (!STATUS_ACTIVE.equals(target) && !STATUS_DISABLED.equals(target)) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "status 只能是 ACTIVE 或 DISABLED：" + dto.status());
        }
        if (target.equals(entity.getStatus())) {
            return toVO(entity);
        }
        knowledgeBaseMapper.updateStatus(kbId, target);
        entity.setStatus(target);
        entity.setUpdatedAt(LocalDateTime.now());
        return toVO(entity);
    }

    @Override
    @Transactional
    public void delete(Long kbId) {
        // 删除不要求 ACTIVE：否则用户停用自己的库之后就再也删不掉了
        requireOwnedByCurrentUser(kbId);
        Long userId = CurrentUserHolder.requireUserId();
        knowledgeBaseMapper.softDelete(kbId, userId);
        documentService.softDeleteByKb(kbId);
        // 不再级联软删 agent_kb_binding：该表归 Agent 模块（核心 A）所有，RAG 只读不写。
        // 残留的绑定行不会被误用 —— 运行时检索要求知识库自身 status = ACTIVE，库已删即不命中。
    }

    /** 内部服务通道豁免归属过滤（内部身份没有 userId）；用户通道按 created_by 过滤 */
    private boolean ownerEnforced() {
        return !InternalCaller.isInternalService();
    }

    /** 取当前用户 id；内部通道返回 null（不校验归属） */
    private Long currentOwner() {
        return ownerEnforced() ? CurrentUserHolder.requireUserId() : null;
    }

    /**
     * 库存在、ACTIVE 且属于当前用户；否则一律 44001。
     *
     * <p>不区分「不存在」与「别人的」：区分开等于对外暴露库的存在性。
     */
    private KnowledgeBaseEntity requireOwned(Long kbId) {
        KnowledgeBaseEntity entity = requireOwnedByCurrentUser(kbId);
        if (!STATUS_ACTIVE.equals(entity.getStatus())) {
            throw new BusinessException(ErrorCode.KNOWLEDGE_BASE_NOT_FOUND, "知识库不存在");
        }
        return entity;
    }

    /**
     * 库存在、未软删且属于当前用户；不要求 ACTIVE。
     *
     * <p>「归属」与「ACTIVE」是两件事：停用的库依然属于创建者，仍然允许删除；
     * 但停用的库不可读改，所以 {@link #requireOwned} 在此之上再叠一层 ACTIVE 校验。
     *
     * <p>取当前用户提到查库之前：未登录请求先拿到 401，再谈库是否存在；
     * 否则「存在/不存在」会通过 401 与 44001 的差别反泄露库的存在性。
     */
    @Override
    public KnowledgeBaseEntity requireOwnedByCurrentUser(Long kbId) {
        Long owner = currentOwner();
        KnowledgeBaseEntity entity = kbId == null ? null : knowledgeBaseMapper.selectById(kbId);
        if (entity == null || entity.getDeletedAt() != null) {
            throw new BusinessException(ErrorCode.KNOWLEDGE_BASE_NOT_FOUND, "知识库不存在");
        }
        if (owner != null && !owner.equals(entity.getCreatedBy())) {
            throw new BusinessException(ErrorCode.KNOWLEDGE_BASE_NOT_FOUND, "知识库不存在");
        }
        return entity;
    }

    @Override
    public KnowledgeBaseEntity requireActive(Long kbId) {
        KnowledgeBaseEntity entity = kbId == null ? null : knowledgeBaseMapper.selectById(kbId);
        if (entity == null || entity.getDeletedAt() != null || !STATUS_ACTIVE.equals(entity.getStatus())) {
            throw new BusinessException(ErrorCode.KNOWLEDGE_BASE_NOT_FOUND, "知识库不存在");
        }
        return entity;
    }

    @Override
    public List<KnowledgeBaseEntity> listActiveByIds(List<Long> kbIds) {
        if (kbIds == null || kbIds.isEmpty()) {
            return List.of();
        }
        List<KnowledgeBaseEntity> rows = knowledgeBaseMapper.selectList(
                new LambdaQueryWrapper<KnowledgeBaseEntity>()
                        .in(KnowledgeBaseEntity::getId, kbIds)
                        .isNull(KnowledgeBaseEntity::getDeletedAt)
                        .eq(KnowledgeBaseEntity::getStatus, STATUS_ACTIVE));
        Map<Long, KnowledgeBaseEntity> byId = new LinkedHashMap<>();
        rows.forEach(row -> byId.put(row.getId(), row));
        List<KnowledgeBaseEntity> ordered = new ArrayList<>();
        for (Long id : kbIds) {
            KnowledgeBaseEntity row = byId.get(id);
            if (row != null) {
                ordered.add(row);
            }
        }
        return ordered;
    }

    private KbVO toVO(KnowledgeBaseEntity entity) {
        return new KbVO(
                Ids.str(entity.getId()),
                entity.getName(),
                entity.getDescription(),
                Ids.str(entity.getEmbeddingModelId()),
                entity.getEmbeddingModel(),
                entity.getEmbeddingDim(),
                entity.getStatus(),
                entity.getDocumentCount(),
                entity.getDefaultTopK(),
                entity.getDefaultScoreThreshold() == null
                        ? null : entity.getDefaultScoreThreshold().doubleValue(),
                toChunkConfigVO(entity.getChunkConfig()),
                toParseConfigVO(entity.getParseConfig()),
                entity.getHybridAlpha() == null ? null : entity.getHybridAlpha().doubleValue(),
                entity.getMaxHitsPerDocument(),
                entity.getIconType(),
                entity.getIconValue(),
                // 生效值：库级优先，库级为 null 时继承全局默认。
                // 前端直接用它展示，不用在前端复算优先级链。
                effectiveTopK(entity),
                effectiveMinScore(entity),
                effectiveHybridAlpha(entity),
                entity.getCreatedAt(),
                entity.getUpdatedAt());
    }

    /** 库级默认切片配置 → 视图；库里没配就是 null（前端展示「跟随全局默认」） */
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

    /** 库级 topK 优先，否则全局默认。 */
    private Integer effectiveTopK(KnowledgeBaseEntity entity) {
        return entity.getDefaultTopK() != null ? entity.getDefaultTopK() : RetrieveDefaults.TOP_K;
    }

    /** 库级解析配置 → 视图；库里没配就是 null（前端展示「全关」） */
    /**
     * 开启「视觉模型兜底」时必须选一条可用的 vision 模型。
     *
     * 为什么在保存时拦：解析时才校验只能事后降级，用户会以为兜底生效了；
     * 保存时校验能把「选错类型 / 选了停用模型」直接挡在配置阶段。
     */
    private void requireVisionModelWhenEnabled(com.minicoze.server.knowledge.dto.ParseConfigDTO dto) {
        if (dto == null || !Boolean.TRUE.equals(dto.cloudVlm())) {
            return;
        }
        if (dto.vlmModelConfigId() == null) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "开启视觉模型兜底时必须选择视觉模型");
        }
        modelCatalogClient.requireVisionModel(dto.vlmModelConfigId(), CurrentUserHolder.requireUserId());
    }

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
     * 生效的混合检索权重：库级优先，否则全局默认 0。
     *
     * <p>🔴 全局默认是 0（纯向量）而不是 0.5：混合检索没有评估基线，
     * 上线即降级不等于「上线了但没人发现它没生效」。
     */
    private Double effectiveHybridAlpha(KnowledgeBaseEntity entity) {
        return entity.getHybridAlpha() != null
                ? entity.getHybridAlpha().doubleValue()
                : RetrieveDefaults.HYBRID_ALPHA;
    }

    /** 库级阈值优先，否则全局默认。 */
    private Double effectiveMinScore(KnowledgeBaseEntity entity) {
        return entity.getDefaultScoreThreshold() != null
                ? entity.getDefaultScoreThreshold().doubleValue()
                : defaultMinScore;
    }
}