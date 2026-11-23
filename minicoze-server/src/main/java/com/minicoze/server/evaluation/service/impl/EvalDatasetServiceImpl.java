package com.minicoze.server.evaluation.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.evaluation.dto.CreateDatasetDTO;
import com.minicoze.server.evaluation.dto.CreateItemsDTO;
import com.minicoze.server.evaluation.dto.UpdateDatasetDTO;
import com.minicoze.server.evaluation.entity.EvalDataset;
import com.minicoze.server.evaluation.entity.EvalDatasetItem;
import com.minicoze.server.evaluation.mapper.ApiEvalDatasetItemMapper;
import com.minicoze.server.evaluation.mapper.ApiEvalDatasetMapper;
import com.minicoze.server.evaluation.service.EvalDatasetService;
import com.minicoze.server.evaluation.support.ParseSupport;
import com.minicoze.server.evaluation.vo.DatasetDetailVO;
import com.minicoze.server.evaluation.vo.DatasetVO;
import com.minicoze.server.openapi.vo.PageResponseVO;
import com.minicoze.server.security.CurrentUserHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 评测集与条目实现。
 *
 * <p>归属校验放在 service 而不是 controller（与 knowledge 模块一致）：
 * 先取当前用户再查库，跨用户一律当「不存在」，避免 401/404 的差异泄露别人的 ID。
 */
@Service
public class EvalDatasetServiceImpl implements EvalDatasetService {

    /** 单次批量新增上限（接口文档 §5.6） */
    private static final int MAX_ITEMS_PER_REQUEST = 50;
    /** 详情里条目每页上限 */
    private static final int MAX_ITEM_PAGE_SIZE = 200;
    /** 列表每页上限，与 MyBatis-Plus 的 setMaxLimit(100) 对齐 */
    private static final int MAX_PAGE_SIZE = 100;

    private final ApiEvalDatasetMapper datasetMapper;
    private final ApiEvalDatasetItemMapper itemMapper;

    public EvalDatasetServiceImpl(ApiEvalDatasetMapper datasetMapper,
                                  ApiEvalDatasetItemMapper itemMapper) {
        this.datasetMapper = datasetMapper;
        this.itemMapper = itemMapper;
    }

    @Override
    public DatasetVO create(CreateDatasetDTO dto) {
        Long userId = CurrentUserHolder.requireUserId();
        EvalDataset entity = new EvalDataset();
        entity.setUserId(userId);
        entity.setName(dto.name().trim());
        entity.setDescription(dto.description());
        LocalDateTime now = LocalDateTime.now();
        entity.setCreatedAt(now);
        entity.setUpdatedAt(now);
        datasetMapper.insert(entity);
        return new DatasetVO(String.valueOf(entity.getId()), entity.getName(),
                entity.getDescription(), 0, entity.getCreatedAt());
    }

    @Override
    public PageResponseVO<DatasetVO> list(int page, int pageSize, String keyword) {
        Long userId = CurrentUserHolder.requireUserId();
        int safePage = Math.max(page, 1);
        int safeSize = Math.min(Math.max(pageSize, 1), MAX_PAGE_SIZE);

        LambdaQueryWrapper<EvalDataset> wrapper = new LambdaQueryWrapper<EvalDataset>()
                .eq(EvalDataset::getUserId, userId)
                .isNull(EvalDataset::getDeletedAt)
                .orderByDesc(EvalDataset::getCreatedAt);
        if (keyword != null && !keyword.isBlank()) {
            wrapper.like(EvalDataset::getName, keyword.trim());
        }
        Page<EvalDataset> result = datasetMapper.selectPage(new Page<>(safePage, safeSize), wrapper);

        List<EvalDataset> records = result.getRecords();
        Map<Long, Long> counts = countItems(records);
        List<DatasetVO> list = records.stream()
                .map(e -> new DatasetVO(String.valueOf(e.getId()), e.getName(), e.getDescription(),
                        counts.getOrDefault(e.getId(), 0L).intValue(), e.getCreatedAt()))
                .collect(Collectors.toList());
        return new PageResponseVO<>(list, result.getTotal(), safePage, safeSize);
    }

    @Override
    public DatasetDetailVO detail(Long datasetId, int itemPage, int itemPageSize) {
        EvalDataset dataset = requireOwned(datasetId);
        int safePage = Math.max(itemPage, 1);
        int safeSize = Math.min(Math.max(itemPageSize, 1), MAX_ITEM_PAGE_SIZE);

        long total = itemMapper.countByDataset(datasetId);
        List<EvalDatasetItem> items = itemMapper.selectPage(
                        new Page<>(safePage, safeSize),
                        new LambdaQueryWrapper<EvalDatasetItem>()
                                .eq(EvalDatasetItem::getDatasetId, datasetId)
                                .isNull(EvalDatasetItem::getDeletedAt)
                                .orderByAsc(EvalDatasetItem::getId))
                .getRecords();

        List<DatasetDetailVO.ItemVO> itemVOs = items.stream()
                .map(i -> new DatasetDetailVO.ItemVO(String.valueOf(i.getId()), i.getInput(),
                        i.getExpectedOutput(), i.getRemark(), i.getCreatedAt()))
                .collect(Collectors.toList());
        return new DatasetDetailVO(String.valueOf(dataset.getId()), dataset.getName(),
                dataset.getDescription(), (int) total, dataset.getCreatedAt(),
                dataset.getUpdatedAt(), itemVOs);
    }

    @Override
    public void update(Long datasetId, UpdateDatasetDTO dto) {
        EvalDataset dataset = requireOwned(datasetId);
        // PATCH 语义：null = 不动；空串 = 清空（两者不能混）
        String name = dto.name() == null ? dataset.getName() : dto.name().trim();
        if (name.isBlank()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "名称不能为空");
        }
        String description = dto.description() == null ? dataset.getDescription() : dto.description();
        datasetMapper.updateMeta(datasetId, name, description);
    }

    @Override
    @Transactional
    public void delete(Long datasetId) {
        requireOwned(datasetId);
        // 先删条目再删头：中途失败时头还在，用户能重试；反过来会产生孤儿条目
        itemMapper.softDeleteByDataset(datasetId);
        datasetMapper.softDelete(datasetId);
    }

    @Override
    public List<DatasetDetailVO.ItemVO> addItems(Long datasetId, CreateItemsDTO dto) {
        requireOwned(datasetId);
        if (dto.items().size() > MAX_ITEMS_PER_REQUEST) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "单次最多 " + MAX_ITEMS_PER_REQUEST + " 条，当前 " + dto.items().size() + " 条");
        }
        List<EvalDatasetItem> entities = new ArrayList<>(dto.items().size());
        LocalDateTime now = LocalDateTime.now();
        for (CreateItemsDTO.ItemDTO item : dto.items()) {
            EvalDatasetItem entity = new EvalDatasetItem();
            // 自定义批量 INSERT 不会触发 @TableId(ASSIGN_ID)，ID 必须自己生成
            entity.setId(IdWorker.getId());
            entity.setDatasetId(datasetId);
            entity.setInput(item.input());
            entity.setExpectedOutput(item.expectedOutput());
            entity.setRemark(item.remark());
            entity.setCreatedAt(now);
            entities.add(entity);
        }
        if (!entities.isEmpty()) {
            itemMapper.insertBatch(entities);
        }
        return entities.stream()
                .map(e -> new DatasetDetailVO.ItemVO(String.valueOf(e.getId()), e.getInput(),
                        e.getExpectedOutput(), e.getRemark(), e.getCreatedAt()))
                .collect(Collectors.toList());
    }

    @Override
    public void deleteItem(Long datasetId, Long itemId) {
        requireOwned(datasetId);
        int affected = itemMapper.softDeleteOne(datasetId, itemId);
        if (affected == 0) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "条目不存在");
        }
    }

    /** 取当前用户自己的评测集；别人的当不存在 */
    private EvalDataset requireOwned(Long datasetId) {
        Long userId = CurrentUserHolder.requireUserId();
        EvalDataset dataset = datasetMapper.selectById(datasetId);
        if (dataset == null || dataset.getDeletedAt() != null
                || !userId.equals(dataset.getUserId())) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "评测集不存在");
        }
        return dataset;
    }

    /** 一次 GROUP BY 取回所有集子的条目数，避免列表页 N+1 */
    private Map<Long, Long> countItems(List<EvalDataset> datasets) {
        if (datasets.isEmpty()) {
            return Map.of();
        }
        List<Long> ids = datasets.stream().map(EvalDataset::getId).collect(Collectors.toList());
        Map<Long, Long> map = new HashMap<>();
        for (ApiEvalDatasetItemMapper.DatasetItemCount row : itemMapper.countByDatasetIds(ids)) {
            map.put(row.getDatasetId(), row.getItemCount());
        }
        return map;
    }
}
