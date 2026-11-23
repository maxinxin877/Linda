package com.minicoze.server.evaluation.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.minicoze.server.evaluation.entity.EvalExperiment;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.math.BigDecimal;

/**
 * api_eval_experiment 持久层（纯注解，无 XML）。
 *
 * <p>状态推进全走原子 UPDATE 而不是「查出来改再存」：
 * 执行引擎是异步线程，前端同时在轮询，读写之间会互相覆盖。
 */
public interface ApiEvalExperimentMapper extends BaseMapper<EvalExperiment> {

    /** queued → running；只允许从未开始态进入，避免重复执行把已完成的实验重跑 */
    @Update("UPDATE api_eval_experiment SET status = 'running', started_at = CURRENT_TIMESTAMP "
            + "WHERE id = #{id} AND status = 'queued'")
    int markRunning(@Param("id") Long id);

    /**
     * 收尾：写终态与四个计数。终态判定规则由引擎算好再传进来，
     * SQL 只负责落库，不做业务判断。
     */
    @Update("UPDATE api_eval_experiment SET status = #{status}, scored_items = #{scoredItems}, "
            + "failed_items = #{failedItems}, average_score = #{averageScore}, "
            + "error_message = #{errorMessage}, finished_at = CURRENT_TIMESTAMP "
            + "WHERE id = #{id}")
    int finish(@Param("id") Long id,
               @Param("status") String status,
               @Param("scoredItems") int scoredItems,
               @Param("failedItems") int failedItems,
               @Param("averageScore") BigDecimal averageScore,
               @Param("errorMessage") String errorMessage);
}
