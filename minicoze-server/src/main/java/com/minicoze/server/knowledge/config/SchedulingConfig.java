package com.minicoze.server.knowledge.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 定时任务开关。
 * <p>RAG 依赖：UPLOADED 超时补偿扫描、retrieve_trace 过期清理。
 * Spring Boot 不会自动开启 @Scheduled，必须有本开关。
 *
 * <p>⚠️ 临时：本类本属基础层 {@code config/}，暂寄在 RAG 模块下，后期迁出或清除。
 */
@Configuration
@EnableScheduling
public class SchedulingConfig {
}
