package com.minicoze.server.evaluation.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.minicoze.server.evaluation.entity.EvalEvaluator;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

/**
 * api_eval_evaluator 持久层（纯注解，无 XML）。
 *
 * <p>本期**不禁止**删除已被实验引用的评估器（接口文档 §八 ④）：
 * 历史报告靠 {@code api_eval_experiment_score} 里的名称与区间快照自解释，不依赖本表。
 */
public interface ApiEvalEvaluatorMapper extends BaseMapper<EvalEvaluator> {

    @Update("UPDATE api_eval_evaluator SET deleted_at = CURRENT_TIMESTAMP, updated_at = CURRENT_TIMESTAMP "
            + "WHERE id = #{id} AND deleted_at IS NULL")
    int softDelete(@Param("id") Long id);
}
