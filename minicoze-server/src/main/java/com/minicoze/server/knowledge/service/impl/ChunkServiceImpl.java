package com.minicoze.server.knowledge.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.knowledge.entity.KnowledgeChunkEntity;
import com.minicoze.server.knowledge.entity.KnowledgeDocumentEntity;
import com.minicoze.server.knowledge.mapper.KnowledgeChunkMapper;
import com.minicoze.server.knowledge.mapper.KnowledgeDocumentMapper;
import com.minicoze.server.knowledge.service.ChunkService;
import com.minicoze.server.knowledge.vo.ChunkVO;
import com.minicoze.server.knowledge.vo.PageVO;
import java.util.List;
import org.springframework.stereotype.Service;

/** 切片只读查询实现（2.10）。 */
@Service
public class ChunkServiceImpl implements ChunkService {

    private final KnowledgeChunkMapper chunkMapper;
    private final KnowledgeDocumentMapper documentMapper;

    public ChunkServiceImpl(KnowledgeChunkMapper chunkMapper, KnowledgeDocumentMapper documentMapper) {
        this.chunkMapper = chunkMapper;
        this.documentMapper = documentMapper;
    }

    @Override
    public PageVO<ChunkVO> listByDocument(String docId, int page, int pageSize) {
        Long id = Ids.parse(docId, "docId");
        KnowledgeDocumentEntity doc = documentMapper.selectById(id);
        if (doc == null || doc.getDeletedAt() != null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "文档不存在");
        }
        int safePage = Pages.checkPage(page);
        int safePageSize = Pages.checkPageSize(pageSize);
        LambdaQueryWrapper<KnowledgeChunkEntity> wrapper = new LambdaQueryWrapper<KnowledgeChunkEntity>()
                .eq(KnowledgeChunkEntity::getDocumentId, id)
                .isNull(KnowledgeChunkEntity::getDeletedAt)
                .orderByAsc(KnowledgeChunkEntity::getChunkOrd);
        Page<KnowledgeChunkEntity> result = chunkMapper.selectPage(
                new Page<>(safePage, safePageSize), wrapper);
        List<ChunkVO> list = result.getRecords().stream()
                .map(row -> new ChunkVO(
                        Ids.str(row.getId()),
                        row.getChunkOrd(),
                        row.getContent(),
                        row.getCharCount(),
                        row.getEnabled()))
                .toList();
        return new PageVO<>(result.getTotal(), result.getCurrent(), result.getSize(), list);
    }
}