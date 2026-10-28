package com.minicoze.server.conversation.controller;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.minicoze.server.common.Result;
import com.minicoze.server.conversation.service.TraceService;
import com.minicoze.server.conversation.vo.TraceVO;
import com.minicoze.server.security.CurrentUserHolder;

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
 */
@Tag(name = "对话-链路追踪", description = "按用户查询对话链路的执行明细与耗时统计")
@RestController
@RequestMapping("/traces")
public class TraceController {

    private final TraceService traceService;

    public TraceController(TraceService traceService) {
        this.traceService = traceService;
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
}