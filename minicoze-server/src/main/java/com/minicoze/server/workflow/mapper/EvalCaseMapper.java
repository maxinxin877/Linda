package com.minicoze.server.workflow.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.minicoze.server.workflow.entity.EvalCaseEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 评测用例。input / expect 都是 JSONB 列，读写走实体上的类型处理器。
 */
@Mapper
public interface EvalCaseMapper extends BaseMapper<EvalCaseEntity> {
}
