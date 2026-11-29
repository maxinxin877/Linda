package com.minicoze.server.workflow.controller;

import com.minicoze.server.common.Result;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.security.TraceIdContext;
import com.minicoze.server.workflow.dto.CreateWorkflowRequestDTO;
import com.minicoze.server.workflow.dto.PublishWorkflowRequestDTO;
import com.minicoze.server.workflow.dto.UpdateWorkflowRequestDTO;
import com.minicoze.server.workflow.dto.RunWorkflowRequestDTO;
import com.minicoze.server.workflow.service.WorkflowService;
import com.minicoze.server.workflow.vo.WorkflowDetailVO;
import com.minicoze.server.workflow.vo.WorkflowVO;
import com.minicoze.server.workflow.vo.WorkflowVersionVO;
import com.fasterxml.jackson.databind.JsonNode;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Tag(name = "工作流-画布管理", description = "工作流画布的增删改查接口")
@RestController
@RequestMapping("/workflows") //类统一前缀
public class WorkflowController {

    private final WorkflowService workflowService;

    public WorkflowController(WorkflowService workflowService) {
        this.workflowService = workflowService;
    }

    @Operation(summary = "新建工作流", description = "创建新画布，状态默认为 draft")
    @PostMapping
    public Result<WorkflowDetailVO> create(@Valid @RequestBody CreateWorkflowRequestDTO request) {
        return Result.success(workflowService.createWorkflow(request));
    }

    @Operation(summary = "获取工作流列表", description = "按更新时间倒序排列")
    @GetMapping
    public Result<Map<String, Object>> list() {
        List<WorkflowVO> list = workflowService.listWorkflows();
        Map<String, Object> data = new HashMap<>();
        data.put("total", list.size());
        data.put("list", list);
        return Result.success(data);
    }
    @Operation(summary = "获取工作流详情", description = "包含画布 definition")
    @GetMapping("/{workflowId}")
    public Result<WorkflowDetailVO> detail(@PathVariable String workflowId) {
        return Result.success(workflowService.getWorkflowDetail(workflowId));
    }

    @Operation(summary = "更新工作流", description = "只更新传入的字段")
    @PutMapping("/{workflowId}")
    public Result<WorkflowDetailVO> update(
            @PathVariable String workflowId,
            @Valid @RequestBody UpdateWorkflowRequestDTO request) {
        return Result.success(workflowService.updateWorkflow(workflowId, request));
    }

    @Operation(summary = "删除工作流", description = "软删除，不物理清理")
    @DeleteMapping("/{workflowId}")
    public Result<Void> delete(@PathVariable String workflowId) {
        workflowService.deleteWorkflow(workflowId);
        return Result.success(null);
    }

    @Operation(summary = "发布工作流",
            description = "把当前画布固化成不可变快照（版本号从 1 递增），并把状态置为 active。"
                    + "发布后 Agent 只跑这一版，编辑器里继续改草稿不影响线上。")
    @PostMapping("/{workflowId}/publish")
    public Result<WorkflowVersionVO> publish(
            @PathVariable String workflowId,
            @RequestBody(required = false) PublishWorkflowRequestDTO request) {
        JsonNode definition = request == null ? null : request.definition();
        String note = request == null ? null : request.note();
        return Result.success(workflowService.publishWorkflow(workflowId, definition, note));
    }

    @Operation(summary = "发布版本列表", description = "按版本号倒序，不含画布内容")
    @GetMapping("/{workflowId}/versions")
    public Result<Map<String, Object>> listVersions(@PathVariable String workflowId) {
        List<WorkflowVersionVO> list = workflowService.listWorkflowVersions(workflowId);
        Map<String, Object> data = new HashMap<>();
        data.put("total", list.size());
        data.put("list", list);
        return Result.success(data);
    }

    @Operation(summary = "查看某个发布版本", description = "含完整画布与入参 schema，用于回溯与对比")
    @GetMapping("/{workflowId}/versions/{versionNo}")
    public Result<Map<String, Object>> getVersion(
            @PathVariable String workflowId,
            @PathVariable Integer versionNo) {
        return Result.success(workflowService.getWorkflowVersion(workflowId, versionNo));
    }

    // 「查询工作流被哪些 Agent 绑定」接口已随绑定表移交核心 A 一并下线：
    // agent_workflow_binding 的读取归 agent 模块，本模块不再直连绑定表，
    // 否则又是跨模块引用对方 Mapper（见 AGENTS.md 二-3）。

    @Operation(summary = "执行工作流",
            description = "同步返回结果；async=true 时立即返回 runId，前端用 GET /workflow-runs/{runId} 轮询进度。"
                    + "失败时 HTTP 仍为 200，但 code≠0 且 data 里带节点明细、耗时与 token 统计。")
    @PostMapping("/run")
    public Result<Map<String, Object>> run(
            @Valid @RequestBody RunWorkflowRequestDTO request,
            @RequestParam(name = "async", required = false, defaultValue = "false") boolean async) {
        String traceId = TraceIdContext.get();

        if (async) {
            return Result.success(workflowService.startWorkflowRunAsync(
                    request.getWorkflowId(),
                    request.getInputParams(),
                    traceId,
                    request.getToolCallId(),
                    request.getAgentId()
            ));
        }

        Map<String, Object> data = workflowService.runWorkflow(
                request.getWorkflowId(),
                request.getVersionNo(),
                request.getInputParams(),
                traceId,
                request.getToolCallId(),
                request.getAgentId()
        );

        if (Boolean.TRUE.equals(data.get("success"))) {
            return Result.success(data);
        }

        // 失败也给 data：前端要按 failedNodeId 高亮、要展示耗时与已产生的 token。
        // 业务码放在 code 上，Python 调用方的判定逻辑不变（它只看 code≠0）。
        int code = (data.get("errorCode") instanceof Number number)
                ? number.intValue()
                : ErrorCode.INTERNAL_ERROR.getCode();
        String message = (data.get("errorMessage") instanceof String text)
                ? text
                : "工作流执行失败";
        return new Result<>(code, message, data);
    }
}
