package com.minicoze.server.conversation.controller;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.minicoze.server.common.Result;
import com.minicoze.server.conversation.service.TraceService;
import com.minicoze.server.conversation.service.TraceStatsService;
import com.minicoze.server.conversation.vo.TraceVO;
import com.minicoze.server.conversation.vo.WorkbenchStatsVO;
import com.minicoze.server.knowledge.service.RetrieveTraceQueryService;
import com.minicoze.server.knowledge.vo.RetrieveTraceVO;
import com.minicoze.server.plugin.service.PluginInvocationQueryService;
import com.minicoze.server.plugin.vo.PluginInvocationVO;
import com.minicoze.server.security.CurrentUserHolder;
import com.minicoze.server.workflow.service.WorkflowRunQueryService;
import com.minicoze.server.workflow.vo.WorkflowRunVO;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;

/**
 * 链路查询。
 *
 * 详情必须校验 user_id：{@code TraceService#detail} 的 SQL 带
 * {@code AND user_id = ?}，不匹配与不存在同返 40400。不要复用
 * {@code AgentTraceMapper#selectIdentityByTraceId}（那条刻意不带归属条件），
 * 否则任何登录用户改 traceId 就能看别人的链路详情。
 *
 * 三个钻取接口（plugins / retrievals / workflow-runs）的归属校验一律走
 * {@code traceService.detail}：插件调用、检索记录、工作流运行这三张表都没有 user_id 列，
 * 只有 agent_trace 有。少了这一步，任何登录用户拿别人的 traceId 就能读出别人的
 * 工具入参和检索文本——那比看别人的汇总数字严重得多。
 */
@Tag(name = "对话-链路追踪", description = "按用户查询对话链路的执行明细与耗时统计")
@RestController
@RequestMapping("/traces")
public class TraceController {

    private final TraceService traceService;
    private final TraceStatsService traceStatsService;
    private final PluginInvocationQueryService pluginInvocationQueryService;
    private final RetrieveTraceQueryService retrieveTraceQueryService;
    private final WorkflowRunQueryService workflowRunQueryService;

    public TraceController(TraceService traceService,
            TraceStatsService traceStatsService,
            PluginInvocationQueryService pluginInvocationQueryService,
            RetrieveTraceQueryService retrieveTraceQueryService,
            WorkflowRunQueryService workflowRunQueryService) {
        this.traceService = traceService;
        this.traceStatsService = traceStatsService;
        this.pluginInvocationQueryService = pluginInvocationQueryService;
        this.retrieveTraceQueryService = retrieveTraceQueryService;
        this.workflowRunQueryService = workflowRunQueryService;
    }

    /** GET /api/traces 链路列表（当前用户） */
    @Operation(summary = "链路列表",
            description = "只返回当前用户的链路，按开始时间倒序。三个过滤条件都可选，同时传是 AND 关系。"
                    + "耗时字段 durationMs / firstTokenMs 均为整数毫秒。")
    @GetMapping
    public Result<List<TraceVO>> page(
            @Parameter(description = "链路状态：RUNNING / SUCCEEDED / FAILED / ABORTED / TIMEOUT")
            @RequestParam(required = false) String status,
            @Parameter(description = "按会话过滤")
            @RequestParam(required = false) Long conversationId,
            @Parameter(description = "按 Agent 过滤")
            @RequestParam(required = false) Long agentId,
            @Parameter(description = "返回条数，默认 20，上限 100")
            @RequestParam(required = false, defaultValue = "20") int limit,
            @Parameter(description = "偏移量，默认 0")
            @RequestParam(required = false, defaultValue = "0") long offset) {
        Long userId = CurrentUserHolder.requireUserId();
        int size = Math.min(Math.max(limit, 1), 100);
        return Result.success(traceService.page(userId, status, conversationId, agentId,
                size, Math.max(offset, 0)));
    }

    /** GET /api/traces/{traceId} 链路详情 */
    @Operation(summary = "链路详情",
            description = "链路不属于当前用户或不存在，统一返回 40400（不区分，避免探测他人 traceId 是否存在）。")
    @GetMapping("/{traceId}")
    public Result<TraceVO> detail(
            @Parameter(description = "链路 id（32 位小写 hex）", required = true)
            @PathVariable String traceId) {
        Long userId = CurrentUserHolder.requireUserId();
        return Result.success(traceService.detail(traceId, userId));
    }

    /** GET /api/traces/{traceId}/plugins 该链路的插件工具调用明细 */
    @Operation(summary = "链路下的插件调用",
            description = "返回该链路内每次插件工具调用的入参/出参/耗时/错误。"
                    + "链路未调用插件时返回空数组。链路不属于当前用户时返回 40400。")
    @GetMapping("/{traceId}/plugins")
    public Result<List<PluginInvocationVO>> plugins(
            @Parameter(description = "链路 id（32 位小写 hex）", required = true)
            @PathVariable String traceId) {
        requireOwnedTrace(traceId);
        return Result.success(pluginInvocationQueryService.listByTraceId(traceId));
    }

    /** GET /api/traces/{traceId}/retrievals 该链路的知识库检索明细 */
    @Operation(summary = "链路下的知识库检索",
            description = "返回该链路内每次知识库检索的查询文本、涉及库、命中切片与相似度。"
                    + "returnedCount 为 0 是正常结果（未命中），不是错误。")
    @GetMapping("/{traceId}/retrievals")
    public Result<List<RetrieveTraceVO>> retrievals(
            @Parameter(description = "链路 id（32 位小写 hex）", required = true)
            @PathVariable String traceId) {
        requireOwnedTrace(traceId);
        return Result.success(retrieveTraceQueryService.listByTraceId(traceId));
    }

    /** GET /api/traces/{traceId}/workflow-runs 该链路的工作流运行明细（含节点） */
    @Operation(summary = "链路下的工作流运行",
            description = "返回该链路内每次工作流运行及其节点耗时。"
                    + "durationMs 由起止时间现算，运行未结束时为 null。")
    @GetMapping("/{traceId}/workflow-runs")
    public Result<List<WorkflowRunVO>> workflowRuns(
            @Parameter(description = "链路 id（32 位小写 hex）", required = true)
            @PathVariable String traceId) {
        requireOwnedTrace(traceId);
        return Result.success(workflowRunQueryService.listByTraceId(traceId));
    }

    /** GET /api/traces/stats 工作台运行统计（当前用户，按时间窗口） */
    @Operation(summary = "运行统计",
            description = "统计当前用户在最近 N 天内的顶层链路：总数、成功/失败/中断/进行中、"
                    + "成功率、token 总量与均值、平均首 token、平均/中位/P95 耗时，以及按天趋势。"
                    + "只统计顶层链路（不含工具与工作流内部子链路）。"
                    + "成功率的分母是已结束链路（排除进行中）。")
    @GetMapping("/stats")
    public Result<WorkbenchStatsVO> stats(
            @Parameter(description = "统计窗口天数，1..90，默认 7；超出范围自动夹紧")
            @RequestParam(required = false, defaultValue = "7") int days) {
        Long userId = CurrentUserHolder.requireUserId();
        return Result.success(traceStatsService.stats(userId, days));
    }

    /**
     * 归属校验。复用 detail() 而不是新写一条 select：
     * 它已经带 {@code AND user_id = ?}，异常口径也是现成的 40400。
     * 返回值刻意丢弃——这里只关心"这个人能不能看这条链路"。
     */
    private void requireOwnedTrace(String traceId) {
        traceService.detail(traceId, CurrentUserHolder.requireUserId());
    }
}