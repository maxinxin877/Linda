package com.minicoze.server.workflow.service;

import java.util.List;
import java.util.Map;

import com.minicoze.server.workflow.vo.WorkflowRunVO;

/**
 * 工作流运行记录查询。
 *
 * 与 WorkflowService 分开：这边只读，不参与运行调度，也不该被运行链路依赖。
 * 归属校验的两种口径：
 * - listByTraceId：调用方（TraceController）已按链路做过鉴权，这里不再过滤；
 * - listRuns：必须传当前用户 id，因为 workflow_run 没有 user_id 列，
 *   只能按"工作流属于我"反推（详见实现里的取舍注释）。
 */
public interface WorkflowRunQueryService {

    /**
     * 按链路 id 查该链路下的全部工作流运行，按开始时间升序，每次运行带上自己的节点。
     * 链路未调用工作流时返回空列表。
     */
    List<WorkflowRunVO> listByTraceId(String traceId);

    /**
     * 运行记录分页列表：只返回当前用户名下的工作流运行。
     *
     * 参数全部用字符串接收（项目约定：浏览器出入参一律字符串，雪花 id 走 Long 会丢精度）。
     * workflowId / status 为空表示不过滤；status 只接受 running / success / failed，
     * 传别的值直接报参数错误——静默忽略筛选条件最危险，前端会以为筛选生效了。
     *
     * 返回 {total, page, pageSize, list}，list 元素为 WorkflowRunSummaryVO，
     * 按 started_at 倒序（列表第一眼要的是最近发生了什么）。
     */
    Map<String, Object> listRuns(Long currentUserId, String workflowId, String status,
                                 int page, int pageSize);
}
