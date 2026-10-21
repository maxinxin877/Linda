package com.minicoze.server.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 定时任务开关。
 * <p>RAG 依赖：UPLOADED 超时补偿扫描、retrieve_trace 过期清理。
 * Spring Boot 不会自动开启 @Scheduled，必须有本开关。
 */
@Configuration
@EnableScheduling
public class SchedulingConfig {
}
