package com.minicoze.server.system.controller;

import com.minicoze.server.common.Result;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 健康检查：对外路径 /api/health（context-path=/api + @RequestMapping("/health")）。
 * <p>不使用 Spring Boot Actuator，自行实现；返回结构与 Python 侧保持一致。
 */
@Tag(name = "健康检查", description = "服务存活探针（不使用 Spring Boot Actuator）")
@RestController
@RequestMapping("/health")
public class HealthController {

    @Operation(summary = "健康检查", description = "统一结构：data.service=minicoze-server、data.status=up")
    @GetMapping
    public Result<Map<String, String>> health() {
        // 使用 LinkedHashMap 固定键顺序：service, status
        Map<String, String> data = new LinkedHashMap<>();
        data.put("service", "minicoze-server");
        data.put("status", "up");
        return Result.success(data);
    }
}
