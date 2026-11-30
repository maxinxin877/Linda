package com.minicoze.server.evaluation.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.minicoze.server.evaluation.entity.EvalExperimentItem;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * api_eval_experiment_item 持久层（纯注解，无 XML）。
 */
public interface ApiEvalExperimentItemMapper extends BaseMapper<EvalExperimentItem> {

    /**
     * 批量插入逐条结果。
     *
     * <p>不用 {@code BaseMapper} 逐条 insert：一次实验最多几百条，
     * 逐条发 SQL 在本地不明显，但每次都是独立往返，写满一屏日志还看不清哪次失败。
     */
    @Insert({"<script>",
            "INSERT INTO api_eval_experiment_item",
            "(id, experiment_id, item_id, input, expected_output, actual_output, status,",
            " duration_ms, tokens, trace_id, error_code, error_message, created_at)",
            "VALUES",
            "<foreach collection='list' item='it' separator=','>",
            "(#{it.id}, #{it.experimentId}, #{it.itemId}, #{it.input}, #{it.expectedOutput},",
            " #{it.actualOutput}, #{it.status}, #{it.durationMs}, #{it.tokens}, #{it.traceId},",
            " #{it.errorCode}, #{it.errorMessage}, #{it.createdAt})",
            "</foreach>",
            "</script>"})
    int insertBatch(@Param("list") List<EvalExperimentItem> list);
}
