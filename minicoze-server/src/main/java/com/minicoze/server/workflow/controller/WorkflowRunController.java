package com.minicoze.server.workflow.controller;

import com.minicoze.server.common.Result;
import com.minicoze.server.workflow.service.WorkflowService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 工作流运行记录只读接口。
 *
 * <p>存在的理由：{@code POST /workflows/run} 是同步阻塞的，执行期间它自己的响应还没回来，
 * 前端拿不到任何"过程中的状态"。异步运行（{@code ?async=true}）拿到 runId 之后，
 * 靠这里的轮询把节点状态刷到画布上（running / success / failed / skipped）。
 *
 * <p>刻意不做 SSE：一期没有事件通道，加推送要动整条执行链路；1 秒轮询在 MVP 完全够用。
 */
@Tag(name = "工作流-运行记录", description = "按 runId 查询运行快照，供前端轮询")
@RestController
@RequestMapping("/workflow-runs")
public class WorkflowRunController {

    private final WorkflowService workflowService;

    public WorkflowRunController(WorkflowService workflowService) {
        this.workflowService = workflowService;
    }

    @Operation(summary = "按运行 ID 查快照",
            description = "返回 status / durationMs / usage / nodeResults / failedNodeId。"
                    + "运行未结束时 durationMs 为 null；运行不属于当前用户时返回 40400。")
    @GetMapping("/{runId}")
    public Result<Map<String, Object>> detail(
            @Parameter(description = "运行 ID（雪花）", required = true)
            @PathVariable String runId) {
        return Result.success(workflowService.getRunDetail(runId));
    }
}
