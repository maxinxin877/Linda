package com.minicoze.server.workflow.controller;

import com.minicoze.server.common.Result;
import com.minicoze.server.dto.CreateWorkflowRequestDTO;
import com.minicoze.server.dto.UpdateWorkflowRequestDTO;
import com.minicoze.server.dto.RunWorkflowRequestDTO;
import com.minicoze.server.workflow.service.AgentWorkflowBindingService;
import com.minicoze.server.workflow.service.WorkflowService;
import com.minicoze.server.vo.BindingVO;
import com.minicoze.server.vo.WorkflowDetailVO;
import com.minicoze.server.vo.WorkflowVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@Tag(name = "工作流-画布管理", description = "工作流画布的增删改查接口")
@RestController
@RequestMapping("/workflows")
public class WorkflowController {

    private final WorkflowService workflowService;
    private final AgentWorkflowBindingService bindingService; // 新增注入

    public WorkflowController(WorkflowService workflowService, AgentWorkflowBindingService bindingService) {
        this.workflowService = workflowService;
        this.bindingService = bindingService;
    }

    @Operation(summary = "新建工作流", description = "创建新画布，状态默认为 draft")
    @PostMapping
    public Result<WorkflowDetailVO> create(@Valid @RequestBody CreateWorkflowRequestDTO request) {
        return Result.success(workflowService.createWorkflow(request));
    }

    @Operation(summary = "获取工作流列表", description = "按更新时间倒序排列")
    @GetMapping
    public Result<List<WorkflowVO>> list() {
        return Result.success(workflowService.listWorkflows());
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

    // ===== 这里是新增的契约接口 =====
    @Operation(summary = "查询工作流被哪些 Agent 绑定", description = "删除工作流前置校验，做删除保护")
    @GetMapping("/{workflowId}/bind-agents")
    public Result<List<BindingVO>> listAgentsByWorkflow(@PathVariable String workflowId) {
        return Result.success(bindingService.listAgentsByWorkflow(workflowId));
    }

    // ================= 新增运行接口 =================

    @Operation(summary = "执行工作流", description = "核心 E 或测试调用此接口运行工作流")
    @PostMapping("/run")
    public Result<String> run(
            @RequestHeader(value = "X-Trace-Id", required = false) String traceId,
            @Valid @RequestBody RunWorkflowRequestDTO request) {

        if (traceId == null || traceId.trim().isEmpty()) {
            traceId = java.util.UUID.randomUUID().toString().replace("-", "");
        }

        String result = workflowService.runWorkflow(
                request.getWorkflowId(),
                request.getInputParams(),
                traceId,
                request.getToolCallId()
        );
        return Result.success(result);
    }

}