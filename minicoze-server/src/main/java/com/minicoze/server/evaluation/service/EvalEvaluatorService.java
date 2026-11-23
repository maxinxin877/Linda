package com.minicoze.server.evaluation.service;

import com.minicoze.server.evaluation.dto.CreateEvaluatorDTO;
import com.minicoze.server.evaluation.dto.UpdateEvaluatorDTO;
import com.minicoze.server.evaluation.vo.EvaluatorDetailVO;
import com.minicoze.server.evaluation.vo.EvaluatorVO;
import com.minicoze.server.openapi.vo.PageResponseVO;

public interface EvalEvaluatorService {

    EvaluatorVO create(CreateEvaluatorDTO dto);

    PageResponseVO<EvaluatorVO> list(int page, int pageSize, String type, String keyword);

    EvaluatorDetailVO detail(Long evaluatorId);

    void update(Long evaluatorId, UpdateEvaluatorDTO dto);

    /**
     * 删除评估器。本期**允许**删已被实验引用的（接口文档 §八 ④）：
     * 历史报告靠 {@code api_eval_experiment_score} 里的名称与区间快照自解释。
     */
    void delete(Long evaluatorId);
}
