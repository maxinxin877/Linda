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

 /**
 * 链路查询。
 *
 * 🔴 详情必须校验 user_id：TraceService#detail 把 AND user_id = ?
 * 写进了 SQL，不匹配与不存在返回同一个 40400。若图省事复用
 * AgentTraceMapper#selectIdentityByTraceId（那条刻意不带归属条件），
 * 任何登录用户改一下 URL 里的 traceId 就能看别人的链路详情。
 */
@RestController
@RequestMapping("/traces")
public class TraceController {

    private final TraceService traceService;

    public TraceController(TraceService traceService) {
        this.traceService = traceService;
    }

    /** GET /api/traces 链路列表（当前用户） */
    @GetMapping
    public Result<List<TraceVO>> page(@RequestParam(required = false) String status,
                                      @RequestParam(required = false, defaultValue = "20") int limit,
                                      @RequestParam(required = false, defaultValue = "0") long offset) {
        Long userId = CurrentUserHolder.requireUserId();
        int size = Math.min(Math.max(limit, 1), 100);
        return Result.success(traceService.page(userId, status, size, Math.max(offset, 0)));
    }

    /** GET /api/traces/{traceId} 链路详情 */
    @GetMapping("/{traceId}")
    public Result<TraceVO> detail(@PathVariable String traceId) {
        Long userId = CurrentUserHolder.requireUserId();
        return Result.success(traceService.detail(traceId, userId));
    }
}
