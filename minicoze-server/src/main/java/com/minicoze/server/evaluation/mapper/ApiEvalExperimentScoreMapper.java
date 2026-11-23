package com.minicoze.server.evaluation.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.minicoze.server.evaluation.entity.EvalExperimentScore;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * api_eval_experiment_score 持久层（纯注解，无 XML）。
 */
public interface ApiEvalExperimentScoreMapper extends BaseMapper<EvalExperimentScore> {

    /**
     * 批量插入得分。
     *
     * <p>行数是「条目数 × 评估器数」：50 条 × 3 个评估器就是 150 行，
     * 逐条 insert 会让实验收尾阶段明显变慢。
     */
    @Insert({"<script>",
            "INSERT INTO api_eval_experiment_score",
            "(id, experiment_id, experiment_item_id, evaluator_id, status,",
            " evaluator_name, evaluator_type, score, score_min, score_max,",
            " reason, error_message, created_at)",
            "VALUES",
            "<foreach collection='list' item='s' separator=','>",
            "(#{s.id}, #{s.experimentId}, #{s.experimentItemId}, #{s.evaluatorId}, #{s.status},",
            " #{s.evaluatorName}, #{s.evaluatorType}, #{s.score}, #{s.scoreMin}, #{s.scoreMax},",
            " #{s.reason}, #{s.errorMessage}, #{s.createdAt})",
            "</foreach>",
            "</script>"})
    int insertBatch(@Param("list") List<EvalExperimentScore> list);
}
