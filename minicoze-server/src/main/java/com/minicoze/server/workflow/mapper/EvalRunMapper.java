package com.minicoze.server.workflow.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.minicoze.server.workflow.entity.EvalRunEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 批量评测记录。汇总字段（passed / failed / skipped / total_tokens）在批次结束时一次写回，
 * 轮询接口因此只查一行就能画出进度。
 */
@Mapper
public interface EvalRunMapper extends BaseMapper<EvalRunEntity> {
}
