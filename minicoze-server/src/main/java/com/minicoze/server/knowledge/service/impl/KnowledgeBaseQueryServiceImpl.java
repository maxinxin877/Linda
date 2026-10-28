package com.minicoze.server.knowledge.service.impl;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.knowledge.entity.KnowledgeBaseEntity;
import com.minicoze.server.knowledge.service.KnowledgeBaseQueryService;
import com.minicoze.server.knowledge.service.KnowledgeBaseService;
import com.minicoze.server.knowledge.vo.KbBriefVO;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import org.springframework.stereotype.Service;

/**
 * {@link KnowledgeBaseQueryService} 的实现。
 *
 * <p>复用 {@link KnowledgeBaseService#listActiveByIds} 的单次 IN 查询（不产生 N+1）：
 * 那里的语义已经是「ACTIVE + 未软删 + 顺序与入参一致 + 缺失的库不在返回中」，
 * 本类只补上「去重 / 跳过 null 元素 / 上限校验 / 转摘要 VO」。
 */
@Service
public class KnowledgeBaseQueryServiceImpl implements KnowledgeBaseQueryService {

    /** 入参上限，与检索接口的 MAX_KB_IDS 对齐 */
    private static final int MAX_KB_IDS = 50;

    private final KnowledgeBaseService knowledgeBaseService;

    public KnowledgeBaseQueryServiceImpl(KnowledgeBaseService knowledgeBaseService) {
        this.knowledgeBaseService = knowledgeBaseService;
    }

    @Override
    public List<KbBriefVO> listAvailableByIds(List<Long> kbIds) {
        if (kbIds == null || kbIds.isEmpty()) {
            return List.of();
        }
        if (kbIds.size() > MAX_KB_IDS) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "kbIds 最多 " + MAX_KB_IDS + " 个");
        }
        List<Long> ids = new ArrayList<>(new LinkedHashSet<>(kbIds.stream()
                .filter(java.util.Objects::nonNull)
                .toList()));
        if (ids.isEmpty()) {
            return List.of();
        }
        return knowledgeBaseService.listActiveByIds(ids).stream()
                .map(KnowledgeBaseQueryServiceImpl::toBrief)
                .toList();
    }

    private static KbBriefVO toBrief(KnowledgeBaseEntity entity) {
        return new KbBriefVO(entity.getId(), entity.getName(), entity.getDescription());
    }
}
