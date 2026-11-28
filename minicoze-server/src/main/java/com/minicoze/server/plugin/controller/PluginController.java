package com.minicoze.server.plugin.controller;

import com.minicoze.server.common.Result;
import com.minicoze.server.plugin.dto.CreatePluginRequestDTO;
import com.minicoze.server.plugin.dto.CreatePluginToolRequestDTO;
import com.minicoze.server.plugin.dto.TestToolRequestDTO;
import com.minicoze.server.plugin.dto.UpdatePluginRequestDTO;
import com.minicoze.server.plugin.dto.UpdatePluginToolRequestDTO;
import com.minicoze.server.plugin.dto.UpdateStatusRequestDTO;
import com.minicoze.server.plugin.service.PluginService;
import com.minicoze.server.plugin.vo.PluginDetailVO;
import com.minicoze.server.plugin.vo.PluginVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Tag(name = "插件管理", description = "插件与工具的增删改查接口")
@RestController
@RequestMapping("/plugins")
public class PluginController {

    private final PluginService pluginService;

    public PluginController(PluginService pluginService) {
        this.pluginService = pluginService;
    }

    @Operation(summary = "创建插件")
    @PostMapping
    public Result<PluginDetailVO> create(@Valid @RequestBody CreatePluginRequestDTO request) {
        return Result.success(pluginService.createPlugin(request));
    }

    @Operation(summary = "获取插件列表")
    @GetMapping
    public Result<Map<String, Object>> list(
            @RequestParam(value = "keyword", required = false) String keyword,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize) {

        // 1. 查询数据
        List<PluginVO> list = pluginService.listPlugins(keyword);

        // 2. 组装契约规定的格式
        Map<String, Object> data = new HashMap<>();
        data.put("total", list.size());
        data.put("page", page);
        data.put("pageSize", pageSize);
        data.put("list", list);

        return Result.success(data);
    }

    @Operation(summary = "获取插件详情（含工具）")
    @GetMapping("/{id}")
    public Result<PluginDetailVO> detail(@PathVariable String id) {
        return Result.success(pluginService.getPluginDetail(id));
    }

    @Operation(summary = "在插件下新建工具")
    @PostMapping("/{id}/tools")
    public Result<PluginDetailVO> addTool(@PathVariable String id, @Valid @RequestBody CreatePluginToolRequestDTO request) {
        return Result.success(pluginService.addTool(id, request));
    }

    @Operation(summary = "测试工具执行")
    @PostMapping("/{id}/tools/{toolId}/test")
    public Result<Map<String, Object>> testTool(
            @PathVariable String id, @PathVariable String toolId, @Valid @RequestBody TestToolRequestDTO request) {
        return Result.success(pluginService.testTool(id, toolId, request));
    }

    @Operation(summary = "修改插件", description = "只改名称 / 描述 / 图标；code 不允许修改")
    @PutMapping("/{id}")
    public Result<PluginDetailVO> update(@PathVariable String id,
                                         @Valid @RequestBody UpdatePluginRequestDTO request) {
        return Result.success(pluginService.updatePlugin(id, request));
    }

    /**
     * 启用 / 停用用 PATCH 而不是 PUT：只改 status 一个字段，
     * 用 PUT 会让调用方以为要提交完整资源。
     */
    @Operation(summary = "启用/停用插件", description = "内置插件不可停用")
    @PatchMapping("/{id}/status")
    public Result<PluginDetailVO> updateStatus(@PathVariable String id,
                                               @Valid @RequestBody UpdateStatusRequestDTO request) {
        return Result.success(pluginService.updatePluginStatus(id, request.getStatus()));
    }

    @Operation(summary = "删除插件", description = "软删除并连带软删其下工具；内置插件与仍被 Agent 绑定的插件不可删")
    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable String id) {
        pluginService.deletePlugin(id);
        return Result.success(null);
    }

    @Operation(summary = "修改工具", description = "只改名称 / 描述 / 参数 / 输出参数 / HTTP 配置；code 与 type 不可改")
    @PutMapping("/{id}/tools/{toolId}")
    public Result<PluginDetailVO> updateTool(@PathVariable String id,
                                             @PathVariable String toolId,
                                             @Valid @RequestBody UpdatePluginToolRequestDTO request) {
        return Result.success(pluginService.updateTool(id, toolId, request));
    }

    @Operation(summary = "启用/停用工具", description = "内置工具不可停用")
    @PatchMapping("/{id}/tools/{toolId}/status")
    public Result<PluginDetailVO> updateToolStatus(@PathVariable String id,
                                                   @PathVariable String toolId,
                                                   @Valid @RequestBody UpdateStatusRequestDTO request) {
        return Result.success(pluginService.updateToolStatus(id, toolId, request.getStatus()));
    }

    @Operation(summary = "删除工具", description = "软删除；内置工具不可删")
    @DeleteMapping("/{id}/tools/{toolId}")
    public Result<Void> deleteTool(@PathVariable String id, @PathVariable String toolId) {
        pluginService.deleteTool(id, toolId);
        return Result.success(null);
    }
}