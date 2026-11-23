package com.minicoze.server.evaluation.service;

import com.minicoze.server.evaluation.dto.CreateDatasetDTO;
import com.minicoze.server.evaluation.dto.CreateItemsDTO;
import com.minicoze.server.evaluation.dto.UpdateDatasetDTO;
import com.minicoze.server.evaluation.vo.DatasetDetailVO;
import com.minicoze.server.evaluation.vo.DatasetVO;
import com.minicoze.server.openapi.vo.PageResponseVO;

import java.util.List;

/**
 * 评测集与条目。
 *
 * <p>所有方法都只操作**当前登录用户**的数据；跨用户按不存在处理（40400），
 * 不区分「不存在」与「不是你的」—— 否则调用方可以从错误码反推别人的 ID 存不存在。
 */
public interface EvalDatasetService {

    DatasetVO create(CreateDatasetDTO dto);

    PageResponseVO<DatasetVO> list(int page, int pageSize, String keyword);

    /**
     * 详情：头部 + 当前页条目。
     *
     * @param itemPage     条目页码，从 1 起
     * @param itemPageSize 条目每页上限 200（接口文档 §八 ① 采纳分页）
     */
    DatasetDetailVO detail(Long datasetId, int itemPage, int itemPageSize);

    void update(Long datasetId, UpdateDatasetDTO dto);

    /** 级联软删条目；已完成的实验不受影响（那边存的是快照） */
    void delete(Long datasetId);

    List<DatasetDetailVO.ItemVO> addItems(Long datasetId, CreateItemsDTO dto);

    void deleteItem(Long datasetId, Long itemId);
}
