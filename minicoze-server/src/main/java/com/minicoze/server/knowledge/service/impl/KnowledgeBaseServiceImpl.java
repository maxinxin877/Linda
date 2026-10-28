package com.minicoze.server.knowledge.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.knowledge.entity.KnowledgeBaseEntity;
import com.minicoze.server.knowledge.mapper.KnowledgeBaseMapper;
import com.minicoze.server.knowledge.service.BindingService;
import com.minicoze.server.knowledge.service.DocumentService;
import com.minicoze.server.knowledge.service.KnowledgeBaseService;
import com.minicoze.server.knowledge.service.ModelCatalogClient;
import com.minicoze.server.knowledge.vo.KbVO;
import com.minicoze.server.knowledge.vo.PageVO;
import com.minicoze.server.security.CurrentUserHolder;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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

    /** 库名唯一索引名（V1.1__kb_tables.sql）：只有撞它才映射成 44004 */
    private static final String NAME_UNIQUE_INDEX = "uq_kb_name_active";

    private static final Logger log = LoggerFactory.getLogger(KnowledgeBaseServiceImpl.class);

    private final KnowledgeBaseMapper knowledgeBaseMapper;
    private final ModelCatalogClient modelCatalogClient;
    private final DocumentService documentService;
    private final BindingService bindingService;
    private final ObjectProvider<EnvEmbedder> envEmbedderProvider;

    public KnowledgeBaseServiceImpl(KnowledgeBaseMapper knowledgeBaseMapper,
                                    ModelCatalogClient modelCatalogClient,
                                    DocumentService documentService,
                                    BindingService bindingService,
                                    ObjectProvider<EnvEmbedder> envEmbedderProvider) {
        this.knowledgeBaseMapper = knowledgeBaseMapper;
        this.modelCatalogClient = modelCatalogClient;
        this.documentService = documentService;
        this.bindingService = bindingService;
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
            ModelCatalogClient.EmbeddingModel model = modelCatalogClient.requireEmbeddingModel(modelConfigId);
            embeddingModel = model.modelName();
            embeddingDim = model.embeddingDim() == null ? 0 : model.embeddingDim();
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
    public PageVO<KbVO> list(int page, int pageSize, String keyword) {
        int safePage = Pages.checkPage(page);
        int safePageSize = Pages.checkPageSize(pageSize);
        LambdaQueryWrapper<KnowledgeBaseEntity> wrapper = new LambdaQueryWrapper<KnowledgeBaseEntity>()
                .isNull(KnowledgeBaseEntity::getDeletedAt)
                .orderByDesc(KnowledgeBaseEntity::getCreatedAt)
                .orderByDesc(KnowledgeBaseEntity::getId);
        Long owner = currentOwner();
        if (owner != null) {
            wrapper.eq(KnowledgeBaseEntity::getCreatedBy, owner);
        }
        if (keyword != null && !keyword.isBlank()) {
            // 契约：keyword 对 name 做大小写不敏感的模糊匹配（与 lower(name) 判重谓词一致）
            wrapper.apply("lower(name) LIKE lower({0})", "%" + keyword.trim() + "%");
        }
        Page<KnowledgeBaseEntity> result = knowledgeBaseMapper.selectPage(new Page<>(safePage, safePageSize), wrapper);
        List<KbVO> list = result.getRecords().stream().map(this::toVO).toList();
        return new PageVO<>(result.getTotal(), result.getCurrent(), result.getSize(), list);
    }

    @Override
    public KbVO get(String kbId) {
        return toVO(requireOwned(Ids.parse(kbId, "kbId")));
    }

    @Override
    @Transactional
    public KbVO update(String kbId, com.minicoze.server.knowledge.dto.UpdateKbDTO dto) {
        Long id = Ids.parse(kbId, "kbId");
        KnowledgeBaseEntity entity = requireOwned(id);
        if (dto.embeddingModelId() != null || dto.embeddingModel() != null || dto.embeddingDim() != null) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "不允许修改 embeddingModelId/embeddingModel/embeddingDim，换模只能整库重建");
        }
        String newName = dto.name() == null ? null : dto.name().trim();
        if (newName != null && newName.isEmpty()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "name 不能为空");
        }
        if (newName != null && !newName.equals(entity.getName())
                && knowledgeBaseMapper.countActiveByName(newName, id) > 0) {
            throw new BusinessException(ErrorCode.KNOWLEDGE_BASE_NAME_EXISTS, "库名已存在");
        }
        LambdaUpdateWrapper<KnowledgeBaseEntity> update = new LambdaUpdateWrapper<KnowledgeBaseEntity>()
                .eq(KnowledgeBaseEntity::getId, id)
                .set(KnowledgeBaseEntity::getUpdatedAt, LocalDateTime.now());
        if (newName != null) {
            update.set(KnowledgeBaseEntity::getName, newName);
            entity.setName(newName);
        }
        if (dto.description() != null) {
            update.set(KnowledgeBaseEntity::getDescription, dto.description());
            entity.setDescription(dto.description());
        }
        knowledgeBaseMapper.update(null, update);
        return toVO(entity);
    }

    @Override
    @Transactional
    public void delete(String kbId) {
        Long id = Ids.parse(kbId, "kbId");
        // 删除不要求 ACTIVE：否则用户停用自己的库之后就再也删不掉了
        requireOwnedExisting(id);
        Long userId = CurrentUserHolder.requireUserId();
        knowledgeBaseMapper.softDelete(id, userId);
        documentService.softDeleteByKb(id);
        bindingService.softDeleteByKb(id);
    }

    /** 内部服务通道豁免归属过滤（内部身份没有 userId）；用户通道按 created_by 过滤 */
    private boolean ownerEnforced() {
        return !CurrentUserHolder.isInternalService();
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
        KnowledgeBaseEntity entity = requireOwnedExisting(kbId);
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
    private KnowledgeBaseEntity requireOwnedExisting(Long kbId) {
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
                entity.getCreatedAt());
    }
}