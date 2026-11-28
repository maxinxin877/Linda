package com.minicoze.server.agent.controller;

import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.minicoze.server.agent.dto.AgentQueryDTO;
import com.minicoze.server.agent.dto.CreateAgentRequestDTO;
import com.minicoze.server.agent.dto.SaveDraftRequestDTO;
import com.minicoze.server.agent.dto.SaveKnowledgeBindingsRequestDTO;
import com.minicoze.server.agent.dto.SaveWorkflowBindingsRequestDTO;
import com.minicoze.server.agent.dto.SavePluginBindingsRequestDTO;
import com.minicoze.server.agent.dto.PublishAgentRequestDTO;
import com.minicoze.server.agent.dto.UpdateAgentRequestDTO;
import com.minicoze.server.agent.dto.SaveAgentConfigurationRequestDTO;
import com.minicoze.server.agent.service.AgentService;
import com.minicoze.server.agent.vo.AgentDetailVO;
import com.minicoze.server.agent.vo.AgentDraftVO;
import com.minicoze.server.agent.vo.AgentPageVO;
import com.minicoze.server.agent.vo.SaveDraftVO;
import com.minicoze.server.agent.vo.ResourceBindingVO;
import com.minicoze.server.agent.vo.PluginBindingVO;
import com.minicoze.server.agent.vo.PublishAgentVO;
import com.minicoze.server.agent.vo.AgentRevisionVO;
import com.minicoze.server.agent.vo.AgentConfigurationVO;
import java.util.List;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.Result;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.security.CurrentUserHolder;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

@Tag(name = "Agent 搭建", description = "Agent 创建、查询与列表")
@Validated
@RestController
@RequestMapping("/agents")
public class AgentController {

    private final AgentService agentService;

    public AgentController(AgentService agentService) {
        this.agentService = agentService;
    }

    @Operation(summary = "创建 Agent", description = "创建 Agent 并初始化一条草稿配置")
    @PostMapping
    public Result<AgentDetailVO> create(@RequestBody @Valid CreateAgentRequestDTO request) {
        return Result.success(agentService.create(CurrentUserHolder.requireUserId(), request));
    }

    @Operation(summary = "查询 Agent 列表", description = "仅返回当前登录用户拥有且未删除的 Agent")
    @GetMapping
    public Result<AgentPageVO> list(@Valid @ModelAttribute AgentQueryDTO query) {
        return Result.success(agentService.list(CurrentUserHolder.requireUserId(), query));
    }

    @Operation(summary = "查询 Agent 详情", description = "查询当前登录用户拥有的 Agent 基本信息")
    @GetMapping("/{agentId}")
    public Result<AgentDetailVO> get(@PathVariable String agentId) {
        return Result.success(agentService.get(CurrentUserHolder.requireUserId(), parseId(agentId)));
    }

    @Operation(summary = "更新 Agent 基础信息")
    @PutMapping("/{agentId}")
    public Result<AgentDetailVO> update(
            @PathVariable String agentId,
            @RequestBody @Valid UpdateAgentRequestDTO request) {
        return Result.success(agentService.update(CurrentUserHolder.requireUserId(), parseId(agentId), request));
    }

    @Operation(summary = "查询 Agent 草稿配置")
    @GetMapping("/{agentId}/draft")
    public Result<AgentDraftVO> getDraft(@PathVariable String agentId) {
        return Result.success(agentService.getDraft(CurrentUserHolder.requireUserId(), parseId(agentId)));
    }

    @Operation(summary = "保存 Agent 草稿")
    @PutMapping("/{agentId}/draft")
    public Result<SaveDraftVO> saveDraft(
            @PathVariable String agentId,
            @RequestBody @Valid SaveDraftRequestDTO request) {
        return Result.success(agentService.saveDraft(CurrentUserHolder.requireUserId(), parseId(agentId), request));
    }

    @Operation(summary = "保存 Agent 完整配置")
    @PutMapping("/{agentId}/configuration")
    public Result<AgentConfigurationVO> saveConfiguration(
            @PathVariable String agentId,
            @RequestBody @Valid SaveAgentConfigurationRequestDTO request) {
        return Result.success(agentService.saveConfiguration(CurrentUserHolder.requireUserId(), parseId(agentId), request));
    }

    @Operation(summary = "全量保存 Agent 知识库绑定",
            description = "items 为该 Agent 完整的绑定列表，覆盖旧列表；空数组表示清空全部绑定。绑定按 agentId 生效，不分草稿/发布版本")
    @PutMapping("/{agentId}/knowledge-bases")
    public Result<AgentRevisionVO> saveKnowledgeBindings(@PathVariable String agentId,
                                              @RequestBody @Valid SaveKnowledgeBindingsRequestDTO request) {
        return Result.success(agentService.saveKnowledgeBindings(CurrentUserHolder.requireUserId(), parseId(agentId), request));
    }

    @GetMapping("/{agentId}/knowledge-bases")
    public Result<List<ResourceBindingVO>> getKnowledgeBindings(@PathVariable String agentId) {
        return Result.success(agentService.getKnowledgeBindings(CurrentUserHolder.requireUserId(), parseId(agentId)));
    }

    @DeleteMapping("/{agentId}/knowledge-bases/{kbId}")
    public Result<AgentRevisionVO> deleteKnowledgeBinding(@PathVariable String agentId, @PathVariable String kbId) {
        return Result.success(agentService.deleteKnowledgeBinding(CurrentUserHolder.requireUserId(), parseId(agentId), parseId(kbId)));
    }

    @GetMapping("/{agentId}/workflows")
    public Result<List<ResourceBindingVO>> getWorkflowBindings(@PathVariable String agentId) {
        return Result.success(agentService.getWorkflowBindings(CurrentUserHolder.requireUserId(), parseId(agentId)));
    }

    @PutMapping("/{agentId}/workflows")
    public Result<AgentRevisionVO> saveWorkflowBindings(
            @PathVariable String agentId,
            @RequestBody @Valid SaveWorkflowBindingsRequestDTO request) {
        return Result.success(agentService.saveWorkflowBindings(CurrentUserHolder.requireUserId(), parseId(agentId), request));
    }

    @DeleteMapping("/{agentId}/workflows/{bindId}")
    public Result<AgentRevisionVO> deleteWorkflowBinding(@PathVariable String agentId, @PathVariable String bindId) {
        return Result.success(agentService.deleteWorkflowBinding(CurrentUserHolder.requireUserId(), parseId(agentId), parseId(bindId)));
    }

    @GetMapping("/{agentId}/plugins")
    public Result<List<PluginBindingVO>> getPluginBindings(@PathVariable String agentId) {
        return Result.success(
                agentService.getPluginBindings(CurrentUserHolder.requireUserId(), parseId(agentId)));
    }
    @PutMapping("/{agentId}/plugins")
    public Result<AgentRevisionVO> savePluginBindings(
            @PathVariable String agentId,
            @RequestBody @Valid SavePluginBindingsRequestDTO request) {
        return Result.success(agentService.savePluginBindings(CurrentUserHolder.requireUserId(), parseId(agentId), request));
    }
    @DeleteMapping("/{agentId}/plugins/{pluginId}")
    public Result<AgentRevisionVO> deletePluginBinding(
            @PathVariable String agentId,
            @PathVariable String pluginId) {
        return Result.success(agentService.deletePluginBinding(
                CurrentUserHolder.requireUserId(), parseId(agentId), parseId(pluginId)));
    }

    @PostMapping("/{agentId}/publish")
    public Result<PublishAgentVO> publish(
            @PathVariable String agentId,
            @RequestBody @Valid PublishAgentRequestDTO request) {
        return Result.success(agentService.publish(CurrentUserHolder.requireUserId(), parseId(agentId), request));
    }

    @Operation(summary = "删除 Agent", description = "软删除 Agent 及其插件绑定，删除后不可再访问")
    @DeleteMapping("/{agentId}")
    public Result<Void> delete(@PathVariable String agentId) {
        agentService.delete(CurrentUserHolder.requireUserId(), parseId(agentId));
        return Result.success(null);
    }

    private Long parseId(String rawId) {
        try {
            long id = Long.parseLong(rawId);
            if (id <= 0) {
                throw new NumberFormatException("ID must be positive");
            }
            return id;
        } catch (NumberFormatException ex) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "agentId 格式不正确");
        }
    }
}
