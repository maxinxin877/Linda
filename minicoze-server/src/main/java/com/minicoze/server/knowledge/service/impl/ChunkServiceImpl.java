package com.minicoze.server.knowledge.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.knowledge.entity.KnowledgeBaseEntity;
import com.minicoze.server.knowledge.entity.KnowledgeChunkEntity;
import com.minicoze.server.knowledge.entity.KnowledgeDocumentEntity;
import com.minicoze.server.knowledge.mapper.KnowledgeBaseMapper;
import com.minicoze.server.knowledge.mapper.KnowledgeChunkMapper;
import com.minicoze.server.knowledge.mapper.KnowledgeDocumentMapper;
import com.minicoze.server.knowledge.service.ChunkService;
import com.minicoze.server.knowledge.vo.ChunkVO;
import com.minicoze.server.knowledge.vo.ChunkPositionVO;
import com.minicoze.server.knowledge.vo.PageVO;
import com.minicoze.server.knowledge.support.Ids;
import com.minicoze.server.security.CurrentUserHolder;
import java.util.List;
import org.springframework.stereotype.Service;

/** 切片只读查询实现（2.10）。 */
@Service
public class ChunkServiceImpl implements ChunkService {

    private static final String STATUS_ACTIVE = "ACTIVE";

    private final KnowledgeChunkMapper chunkMapper;
    private final KnowledgeDocumentMapper documentMapper;
    private final KnowledgeBaseMapper knowledgeBaseMapper;

    public ChunkServiceImpl(KnowledgeChunkMapper chunkMapper,
                            KnowledgeDocumentMapper documentMapper,
                            KnowledgeBaseMapper knowledgeBaseMapper) {
        this.chunkMapper = chunkMapper;
        this.documentMapper = documentMapper;
        this.knowledgeBaseMapper = knowledgeBaseMapper;
    }

    @Override
    public PageVO<ChunkVO> listByDocument(Long docId, int page, int pageSize, String keyword, Boolean enabled) {
        // 内部服务通道豁免归属：内部身份没有 userId（principal 非数字），
        // 强行比较会把内部调用全部打成 404
        boolean internal = InternalCaller.isInternalService();
        // 先取用户身份再查文档：否则未登录请求会因「文档存在 / 不存在」拿到不同结果，反过来泄露存在性
        Long userId = internal ? null : CurrentUserHolder.requireUserId();
        KnowledgeDocumentEntity doc = documentMapper.selectById(docId);
        if (doc == null || doc.getDeletedAt() != null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "文档不存在");
        }
        requireVisibleKb(doc.getKbId(), userId);
        int safePage = Pages.checkPage(page);
        int safePageSize = Pages.checkPageSize(pageSize);
        LambdaQueryWrapper<KnowledgeChunkEntity> wrapper = new LambdaQueryWrapper<KnowledgeChunkEntity>()
                .eq(KnowledgeChunkEntity::getDocumentId, docId)
                .isNull(KnowledgeChunkEntity::getDeletedAt)
                .orderByAsc(KnowledgeChunkEntity::getChunkOrd);
        // 筛选下推服务端：前端原来「拉 100 条再本地过滤」，切片超过 100 条就漏结果，
        // 而且过滤与分页无法共存（过滤后总数与分页口径都不对）
        if (keyword != null && !keyword.isBlank()) {
            wrapper.like(KnowledgeChunkEntity::getContent, keyword.trim());
        }
        if (enabled != null) {
            wrapper.eq(KnowledgeChunkEntity::getEnabled, enabled);
        }
        Page<KnowledgeChunkEntity> result = chunkMapper.selectPage(
                new Page<>(safePage, safePageSize), wrapper);
        List<ChunkVO> list = result.getRecords().stream()
                .map(row -> new ChunkVO(
                        Ids.str(row.getId()),
                        row.getChunkOrd(),
                        row.getContent(),
                        row.getEmbedContent(),
                        row.getCharCount(),
                        row.getPageStart(),
                        row.getPageEnd(),
                        row.getEnabled()))
                .toList();
        return new PageVO<>(result.getTotal(), result.getCurrent(), result.getSize(), list);
    }

    @Override
    public ChunkPositionVO position(Long docId, Long chunkId, int pageSize) {
        boolean internal = InternalCaller.isInternalService();
        Long userId = internal ? null : CurrentUserHolder.requireUserId();
        KnowledgeDocumentEntity doc = documentMapper.selectById(docId);
        if (doc == null || doc.getDeletedAt() != null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "文档不存在");
        }
        requireVisibleKb(doc.getKbId(), userId);
        int safePageSize = Pages.checkPageSize(pageSize);
        KnowledgeChunkEntity target = chunkMapper.selectById(chunkId);
        if (target == null || target.getDeletedAt() != null
                || !docId.equals(target.getDocumentId()) || target.getChunkOrd() == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "文档不存在");
        }
        long before = chunkMapper.countActiveBeforeOrd(docId, target.getChunkOrd());
        return new ChunkPositionVO(before / safePageSize + 1, target.getChunkOrd());
    }

    /**
     * 切片归属校验：文档所属知识库必须存在、未删除、ACTIVE，且属于当前用户。
     *
     * <p>🔴 归属校验不能省：切片接口返回切片全文，只校验文档存在的话，
     * 用户 B 能直接读到用户 A 文档的正文，等同于绕过检索侧的所有权限。
     *
     * <p>对外一律 40400：对外暴露的资源是「文档/切片」，不区分「文档不存在」
     * 与「文档属于别人」，否则攻击者可据此枚举他人文档 id。
     */
    private void requireVisibleKb(Long kbId, Long userId) {
        KnowledgeBaseEntity kb = kbId == null ? null : knowledgeBaseMapper.selectById(kbId);
        if (kb == null || kb.getDeletedAt() != null || !STATUS_ACTIVE.equals(kb.getStatus())) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "文档不存在");
        }
        // userId 为 null 表示内部服务通道：内部调用无归属主体，豁免归属判断
        if (userId != null && !userId.equals(kb.getCreatedBy())) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "文档不存在");
        }
    }
}
