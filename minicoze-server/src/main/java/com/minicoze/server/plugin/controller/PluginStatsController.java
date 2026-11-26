package com.minicoze.server.plugin.controller;

import com.minicoze.server.common.Result;
import com.minicoze.server.plugin.service.PluginStatsService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 插件调用统计：给「插件跑得怎么样」提供可读数字。
 *
 * <p>为什么单独一个 Controller 而不是并进 {@code PluginController}：
 * 那个类属于插件的增删改查（写侧为主），统计是只读看板，前端会按秒级轮询，
 * 两者的鉴权粒度、缓存策略、压力特征都不同；合并后一改统计就要动写侧的文件，
 * 冲突成本高于多一个类。
 *
 * <p>路径为什么用 {@code /plugins/stats/**} 与 {@code /plugins/invocations}：
 * 两者都是固定字面量段，与 {@code GET /plugins/{id}} 不冲突（段数不同），
 * 且读起来就是「插件模块下的统计」，不需要额外记一个顶层前缀。
 */
@Tag(name = "插件调用统计", description = "调用成功率、耗时分布与明细钻取")
@RestController
@RequestMapping("/plugins")
public class PluginStatsController {

    private final PluginStatsService pluginStatsService;

    public PluginStatsController(PluginStatsService pluginStatsService) {
        this.pluginStatsService = pluginStatsService;
    }

    @Operation(summary = "插件调用全局概览")
    @GetMapping("/stats/overview")
    public Result<Map<String, Object>> overview(
            @RequestParam(value = "from", required = false) String from,
            @RequestParam(value = "to", required = false) String to) {
        return Result.success(pluginStatsService.overview(from, to));
    }

    @Operation(summary = "单插件按工具聚合的调用统计")
    @GetMapping("/{pluginId}/stats")
    public Result<List<Map<String, Object>>> statsByTool(
            @PathVariable String pluginId,
            @RequestParam(value = "from", required = false) String from,
            @RequestParam(value = "to", required = false) String to) {
        return Result.success(pluginStatsService.statsByTool(pluginId, from, to));
    }

    @Operation(summary = "插件调用明细分页")
    @GetMapping("/invocations")
    public Result<Map<String, Object>> listInvocations(
            @RequestParam(value = "pluginId", required = false) String pluginId,
            @RequestParam(value = "toolCode", required = false) String toolCode,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "callerSource", required = false) String callerSource,
            @RequestParam(value = "from", required = false) String from,
            @RequestParam(value = "to", required = false) String to,
            @RequestParam(value = "page", defaultValue = "1") int page,
            @RequestParam(value = "pageSize", defaultValue = "20") int pageSize) {
        return Result.success(pluginStatsService.listInvocations(
                pluginId, toolCode, status, callerSource, from, to, page, pageSize));
    }
}
