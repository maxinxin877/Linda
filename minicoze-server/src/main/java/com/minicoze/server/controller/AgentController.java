package com.minicoze.server.controller;

import com.minicoze.server.common.Result;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 智能体占位接口：不实现任何业务逻辑。
 * <p>列表类返回 data: []，单对象类返回 data: null。
 */
@Tag(name = "智能体（占位）", description = "骨架阶段占位接口：列表返回 []，单对象返回 null")
@RestController
@RequestMapping("/agents")
public class AgentController {

    /** GET /api/agents —— 列表类占位 */
    @Operation(summary = "智能体列表（占位）", description = "固定返回 data: []")
    @GetMapping
    public Result<List<Object>> list() {
        return Result.success(List.of());
    }

    /** GET /api/agents/{agentId} —— 单对象占位 */
    @Operation(summary = "智能体详情（占位）", description = "固定返回 data: null")
    @GetMapping("/{agentId}")
    public Result<Object> detail(@PathVariable String agentId) {
        return Result.success(null);
    }
}
