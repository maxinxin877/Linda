package com.minicoze.server.workflow.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.minicoze.server.workflow.entity.EvalDatasetEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 评测数据集。BaseMapper 就够：没有跨表查询，
 * 统计类聚合都发生在 eval_run 表上。
 */
@Mapper
public interface EvalDatasetMapper extends BaseMapper<EvalDatasetEntity> {
}
