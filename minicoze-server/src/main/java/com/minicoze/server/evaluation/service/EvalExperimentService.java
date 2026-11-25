package com.minicoze.server.evaluation.service;

import com.minicoze.server.evaluation.dto.CreateExperimentDTO;
import com.minicoze.server.evaluation.vo.EvalReportVO;
import com.minicoze.server.evaluation.vo.ExperimentDetailVO;
import com.minicoze.server.evaluation.vo.ExperimentVO;
import com.minicoze.server.openapi.vo.PageResponseVO;

public interface EvalExperimentService {

    /** 发起实验：校验后落库并异步提交，立即返回 queued */
    Created create(CreateExperimentDTO dto);

    PageResponseVO<ExperimentVO> list(int page, int pageSize, String datasetId, String agentId);

    ExperimentDetailVO detail(Long experimentId);

    EvalReportVO report(Long experimentId);

    /** 发起实验的响应体：前端拿到 ID 后开始轮询 */
    record Created(String experimentId, String status) {
    }
}
