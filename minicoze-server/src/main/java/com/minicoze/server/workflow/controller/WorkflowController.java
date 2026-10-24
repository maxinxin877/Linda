package com.minicoze.server.workflow.controller;

import com.minicoze.server.common.Result;
import com.minicoze.server.security.TraceIdContext;
import com.minicoze.server.workflow.vo.BindingVO;
import com.minicoze.server.workflow.dto.CreateWorkflowRequestDTO;
import com.minicoze.server.workflow.dto.UpdateWorkflowRequestDTO;
import com.minicoze.server.workflow.dto.RunWorkflowRequestDTO;
import com.minicoze.server.workflow.service.AgentWorkflowBindingService;
import com.minicoze.server.workflow.service.WorkflowService;
import com.minicoze.server.workflow.vo.WorkflowDetailVO;
import com.minicoze.server.workflow.vo.WorkflowVO;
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
    private final AgentWorkflowBindingService bindingService;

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

    @Operation(summary = "查询工作流被哪些 Agent 绑定", description = "删除工作流前置校验，做删除保护")
    @GetMapping("/{workflowId}/bind-agents")
    public Result<Map<String, Object>> listAgentsByWorkflow(@PathVariable String workflowId) {

        List<BindingVO> list = bindingService.listAgentsByWorkflow(workflowId);

        // 包装成契约格式
        Map<String, Object> data = new HashMap<>();
        data.put("total", list.size());
        data.put("list", list);

        return Result.success(data);
    }

    @Operation(summary = "执行工作流", description = "核心 E 或测试调用此接口运行工作流")
    @PostMapping("/run")
    public Result<String> run(@Valid @RequestBody RunWorkflowRequestDTO request) {
        String traceId = TraceIdContext.get();

        String result = workflowService.runWorkflow(
                request.getWorkflowId(),
                request.getInputParams(),
                traceId,
                request.getToolCallId(),
                request.getAgentId()
        );
        return Result.success(result);
    }
}