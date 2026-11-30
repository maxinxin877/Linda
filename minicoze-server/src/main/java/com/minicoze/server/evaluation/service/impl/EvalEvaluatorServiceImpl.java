package com.minicoze.server.evaluation.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.evaluation.dto.CreateEvaluatorDTO;
import com.minicoze.server.evaluation.dto.UpdateEvaluatorDTO;
import com.minicoze.server.evaluation.entity.EvalEvaluator;
import com.minicoze.server.evaluation.evaluator.ScoreRanges;
import com.minicoze.server.evaluation.mapper.ApiEvalEvaluatorMapper;
import com.minicoze.server.evaluation.service.EvalEvaluatorService;
import com.minicoze.server.evaluation.support.EvaluatorConfigValidator;
import com.minicoze.server.evaluation.vo.EvaluatorDetailVO;
import com.minicoze.server.evaluation.vo.EvaluatorVO;
import com.minicoze.server.openapi.vo.PageResponseVO;
import com.minicoze.server.security.CurrentUserHolder;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 评估器实现。
 */
@Service
public class EvalEvaluatorServiceImpl implements EvalEvaluatorService {

    private static final int MAX_PAGE_SIZE = 100;

    private final ApiEvalEvaluatorMapper evaluatorMapper;

    public EvalEvaluatorServiceImpl(ApiEvalEvaluatorMapper evaluatorMapper) {
        this.evaluatorMapper = evaluatorMapper;
    }

    @Override
    public EvaluatorVO create(CreateEvaluatorDTO dto) {
        Long userId = CurrentUserHolder.requireUserId();
        Map<String, Object> config =
                EvaluatorConfigValidator.validateAndNormalize(dto.type(), dto.config());

        EvalEvaluator entity = new EvalEvaluator();
        entity.setUserId(userId);
        entity.setName(dto.name().trim());
        entity.setType(dto.type());
        entity.setDescription(dto.description());
        entity.setConfig(config);
        LocalDateTime now = LocalDateTime.now();
        entity.setCreatedAt(now);
        entity.setUpdatedAt(now);
        evaluatorMapper.insert(entity);
        return toVO(entity);
    }

    @Override
    public PageResponseVO<EvaluatorVO> list(int page, int pageSize, String type, String keyword) {
        Long userId = CurrentUserHolder.requireUserId();
        int safePage = Math.max(page, 1);
        int safeSize = Math.min(Math.max(pageSize, 1), MAX_PAGE_SIZE);

        LambdaQueryWrapper<EvalEvaluator> wrapper = new LambdaQueryWrapper<EvalEvaluator>()
                .eq(EvalEvaluator::getUserId, userId)
                .isNull(EvalEvaluator::getDeletedAt)
                .orderByDesc(EvalEvaluator::getCreatedAt);
        if (type != null && !type.isBlank()) {
            wrapper.eq(EvalEvaluator::getType, type.trim());
        }
        if (keyword != null && !keyword.isBlank()) {
            wrapper.like(EvalEvaluator::getName, keyword.trim());
        }
        Page<EvalEvaluator> result = evaluatorMapper.selectPage(new Page<>(safePage, safeSize), wrapper);
        List<EvaluatorVO> list = result.getRecords().stream()
                .map(this::toVO)
                .collect(Collectors.toList());
        return new PageResponseVO<>(list, result.getTotal(), safePage, safeSize);
    }

    @Override
    public EvaluatorDetailVO detail(Long evaluatorId) {
        EvalEvaluator entity = requireOwned(evaluatorId);
        return new EvaluatorDetailVO(
                String.valueOf(entity.getId()),
                entity.getName(),
                entity.getType(),
                entity.getDescription(),
                scoreRangeOf(entity.getConfig()),
                entity.getConfig(),
                entity.getCreatedAt(),
                entity.getUpdatedAt());
    }

    @Override
    public void update(Long evaluatorId, UpdateEvaluatorDTO dto) {
        EvalEvaluator entity = requireOwned(evaluatorId);

        // 改 type 必须同时给 config：两种结构不兼容，只改 type 会把旧结构塞给新类型
        String newType = dto.type() == null ? entity.getType() : dto.type();
        Map<String, Object> newConfig;
        if (dto.config() != null) {
            newConfig = EvaluatorConfigValidator.validateAndNormalize(newType, dto.config());
        } else if (!newType.equals(entity.getType())) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "修改 type 时必须同时提供 config");
        } else {
            newConfig = entity.getConfig();
        }

        EvalEvaluator update = new EvalEvaluator();
        update.setId(evaluatorId);
        update.setName(dto.name() == null ? entity.getName() : dto.name().trim());
        update.setType(newType);
        update.setDescription(dto.description() == null ? entity.getDescription() : dto.description());
        update.setConfig(newConfig);
        update.setUpdatedAt(LocalDateTime.now());
        evaluatorMapper.updateById(update);
    }

    @Override
    public void delete(Long evaluatorId) {
        requireOwned(evaluatorId);
        evaluatorMapper.softDelete(evaluatorId);
    }

    private EvalEvaluator requireOwned(Long evaluatorId) {
        Long userId = CurrentUserHolder.requireUserId();
        EvalEvaluator entity = evaluatorMapper.selectById(evaluatorId);
        if (entity == null || entity.getDeletedAt() != null
                || !userId.equals(entity.getUserId())) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "评估器不存在");
        }
        return entity;
    }

    private EvaluatorVO toVO(EvalEvaluator entity) {
        return new EvaluatorVO(
                String.valueOf(entity.getId()),
                entity.getName(),
                entity.getType(),
                entity.getDescription(),
                scoreRangeOf(entity.getConfig()),
                entity.getCreatedAt());
    }

    /** 从 config 里取区间；取不到按类型给默认值，保证列表页不显示空 */
    private EvaluatorVO.ScoreRange scoreRangeOf(Map<String, Object> config) {
        boolean isCode = config != null && "python".equalsIgnoreCase(String.valueOf(config.get("language")));
        BigDecimal defaultMin = BigDecimal.ZERO;
        BigDecimal defaultMax = isCode ? BigDecimal.ONE : BigDecimal.valueOf(100);
        try {
            BigDecimal[] range = ScoreRanges.of(config, defaultMin, defaultMax);
            return new EvaluatorVO.ScoreRange(range[0], range[1]);
        } catch (IllegalArgumentException ex) {
            return new EvaluatorVO.ScoreRange(defaultMin, defaultMax);
        }
    }
}
