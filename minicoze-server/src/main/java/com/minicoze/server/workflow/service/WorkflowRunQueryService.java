package com.minicoze.server.workflow.service;

import java.util.List;

import com.minicoze.server.workflow.vo.WorkflowRunVO;

/**
 * 链路钻取：按 traceId 查工作流运行明细（含节点）。
 *
 * 与 WorkflowService 分开：这边只是给追踪页面读历史记录，
 * 不参与运行调度，也不该被运行链路依赖。
 * 归属校验由调用方先做，workflow_run 没有 user_id 列。
 */
public interface WorkflowRunQueryService {

    /**
     * 按链路 id 查该链路下的全部工作流运行，按开始时间升序，每次运行带上自己的节点。
     * 链路未调用工作流时返回空列表。
     */
    List<WorkflowRunVO> listByTraceId(String traceId);
}