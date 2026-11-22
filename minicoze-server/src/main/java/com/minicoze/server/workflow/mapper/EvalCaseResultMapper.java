package com.minicoze.server.workflow.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.minicoze.server.workflow.entity.EvalCaseResultEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 单条用例的结果明细。每条用例一行，不做汇总 ——
 * 「哪条没过、为什么没过」必须能逐条查回来。
 */
@Mapper
public interface EvalCaseResultMapper extends BaseMapper<EvalCaseResultEntity> {
}
