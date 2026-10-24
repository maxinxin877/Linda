package com.minicoze.server.workflow.controller;

import com.minicoze.server.common.Result;
import com.minicoze.server.workflow.dto.BindWorkflowRequestDTO;
import com.minicoze.server.workflow.dto.UpdateBindingRequestDTO;
import com.minicoze.server.workflow.service.AgentWorkflowBindingService;
import com.minicoze.server.workflow.vo.BindingVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Tag(name = "工作流-Agent绑定", description = "Agent 挂载、解绑、启停工作流的接口")
@RestController
@RequestMapping("/workflows/agent-bind")
public class AgentWorkflowBindingController {

    private final AgentWorkflowBindingService bindingService;

    public AgentWorkflowBindingController(AgentWorkflowBindingService bindingService) {
        this.bindingService = bindingService;
    }

    @Operation(summary = "绑定工作流", description = "Agent 画布添加工作流工具")
    @PostMapping
    public Result<BindingVO> bind(@Valid @RequestBody BindWorkflowRequestDTO request) {
        return Result.success(bindingService.bindWorkflow(request));
    }

    @Operation(summary = "更新绑定状态", description = "启用/禁用某个工作流工具，或者更新配置")
    @PutMapping("/{bindId}")
    public Result<Void> update(@PathVariable String bindId,
                               @RequestBody UpdateBindingRequestDTO request) {
        bindingService.updateBinding(bindId, request);
        return Result.success(null);
    }

    @Operation(summary = "解绑工作流", description = "软删除绑定记录")
    @DeleteMapping("/{bindId}")
    public Result<Void> unbind(@PathVariable String bindId) {
        bindingService.unbind(bindId);
        return Result.success(null);
    }

    @Operation(summary = "查询某 Agent 绑定的工作流列表", description = "用于展示 Agent 已挂载的工具列表")
    @GetMapping("/list")
    public Result<Map<String, Object>> listByAgent(
            @RequestParam(value = "agentId", required = false) String agentId) {

        // 1. 如果 没传 agentId，默认给个 1001（防止直接报错 500）
        if (agentId == null || agentId.trim().isEmpty()) {
            agentId = "1001";
        }

        // 2. 查询数据
        List<BindingVO> list = bindingService.listBindingsByAgent(agentId);

        // 3. 按照契约包装 total 和 list
        Map<String, Object> data = new HashMap<>();
        data.put("total", list.size());
        data.put("list", list);

        return Result.success(data);
    }
}