package com.minicoze.server.workflow.controller;

import com.minicoze.server.common.Result;
import com.minicoze.server.security.CurrentUserHolder;
import com.minicoze.server.workflow.service.WorkflowRunControlService;
import com.minicoze.server.workflow.service.WorkflowRunQueryService;
import com.minicoze.server.workflow.service.WorkflowService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 工作流运行记录接口：查询（列表 / 详情）与中止。
 *
 * 存在的理由：{@code POST /workflows/run} 是同步阻塞的，执行期间它自己的响应还没回来，
 * 前端拿不到任何"过程中的状态"。异步运行（{@code ?async=true}）拿到 runId 之后，
 * 靠这里的轮询把节点状态刷到画布上（running / success / failed / skipped）。
 *
 * 刻意不做 SSE：一期没有事件通道，加推送要动整条执行链路；1 秒轮询在 MVP 完全够用。
 */
@Tag(name = "工作流-运行记录", description = "运行记录列表与按 runId 查询快照")
@RestController
@RequestMapping("/workflow-runs")
public class WorkflowRunController {

    private final WorkflowService workflowService;
    private final WorkflowRunQueryService workflowRunQueryService;
    private final WorkflowRunControlService workflowRunControlService;

    public WorkflowRunController(WorkflowService workflowService,
            WorkflowRunQueryService workflowRunQueryService,
            WorkflowRunControlService workflowRunControlService) {
        this.workflowService = workflowService;
        this.workflowRunQueryService = workflowRunQueryService;
        this.workflowRunControlService = workflowRunControlService;
    }

    @Operation(summary = "运行记录分页列表",
            description = "只返回当前用户名下工作流的运行。workflowId / status 为空表示不过滤；"
                    + "status 只支持 running / success / failed。按开始时间倒序。"
                    + "返回 {total, page, pageSize, list}，list 不含节点明细与 input/output。")
    @GetMapping
    public Result<Map<String, Object>> list(
            @Parameter(description = "只看某个工作流的运行，雪花 id 字符串")
            @RequestParam(required = false) String workflowId,
            @Parameter(description = "按状态筛选：running / success / failed")
            @RequestParam(required = false) String status,
            @Parameter(description = "页码，从 1 开始")
            @RequestParam(defaultValue = "1") int page,
            @Parameter(description = "每页条数，1~100，默认 20")
            @RequestParam(defaultValue = "20") int pageSize) {
        return Result.success(workflowRunQueryService.listRuns(
                CurrentUserHolder.requireUserId(), workflowId, status, page, pageSize));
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

    @Operation(summary = "请求中止运行",
            description = "只登记中止请求，不存在立即终止：引擎在节点之间（循环体在轮与轮之间）"
                    + "检查到登记后才中断，随即把运行记成 failed。"
                    + "返回 status=cancelling 后前端应继续轮询详情，直到 status 不再是 running。"
                    + "已结束的运行返回 40000；别人的运行与不存在的运行都返回 40400。")
    @PostMapping("/{runId}/cancel")
    public Result<Map<String, Object>> cancel(
            @Parameter(description = "运行 ID（雪花）", required = true)
            @PathVariable String runId) {
        return Result.success(workflowRunControlService.cancelRun(
                CurrentUserHolder.requireUserId(), runId));
    }
}
