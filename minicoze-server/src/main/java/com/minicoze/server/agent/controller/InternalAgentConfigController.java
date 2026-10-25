package com.minicoze.server.agent.controller;
import org.springframework.web.bind.annotation.*;
import com.minicoze.server.agent.dto.AgentConfigQueryDTO;
import com.minicoze.server.agent.service.AgentService;
import com.minicoze.server.agent.vo.AgentRuntimeConfigVO;
import com.minicoze.server.common.Result;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
@Tag(name="Agent 内部配置")
@RestController
@RequestMapping("/internal/agents")
public class InternalAgentConfigController {
 private final AgentService agentService;
 public InternalAgentConfigController(AgentService agentService){this.agentService=agentService;}
 @Operation(summary="查询 Agent 完整运行配置")
 @PostMapping("/config")
 public Result<AgentRuntimeConfigVO> get(@RequestBody @Valid AgentConfigQueryDTO request){return Result.success(agentService.getRuntimeConfig(request));}
}
