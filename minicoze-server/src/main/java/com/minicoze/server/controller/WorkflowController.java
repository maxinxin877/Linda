package com.minicoze.server.controller;

import com.minicoze.server.common.Result;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 工作流占位接口：不实现任何业务逻辑，列表类统一返回 data: []。
 */
@Tag(name = "工作流（占位）", description = "骨架阶段占位接口：列表统一返回 []")
@RestController
@RequestMapping("/workflows")
public class WorkflowController {

    /** GET /api/workflows —— 列表类占位 */
    @Operation(summary = "工作流列表（占位）", description = "固定返回 data: []")
    @GetMapping
    public Result<List<Object>> list() {
        return Result.success(List.of());
    }
}
