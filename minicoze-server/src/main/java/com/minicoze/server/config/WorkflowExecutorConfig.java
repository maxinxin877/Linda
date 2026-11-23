package com.minicoze.server.config;

import java.util.concurrent.ThreadPoolExecutor;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import com.minicoze.server.security.TraceMdcTaskDecorator;

/**
 * 工作流执行专用线程池。
 *
 * <p>刻意独立于 {@link TraceExecutorConfig} 的两个池：工作流单次执行是「长任务」
 * （LLM 节点动辄几秒），混进 traceExecutor 会和 Agent 元数据查询抢线程。
 *
 * <p>调用方：工作流节点执行、测评管理（{@code evaluation} 模块的实验执行引擎）。
 * 测评单条就是一次 LLM 调用，性质与工作流节点一致，因此复用同一个池，
 * 不为它单独再开一个 —— 线程池多了反而更难看清「到底是谁把线程占满了」。
 *
 */
@Configuration
public class WorkflowExecutorConfig {

    /** 业务侧注入用：@Qualifier(WorkflowExecutorConfig.WORKFLOW_EXECUTOR) */
    public static final String WORKFLOW_EXECUTOR = "workflowExecutor";

    @Bean(name = WORKFLOW_EXECUTOR)
    public ThreadPoolTaskExecutor workflowExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(5);
        executor.setMaxPoolSize(10);
        executor.setQueueCapacity(50);
        executor.setKeepAliveSeconds(60);
        executor.setThreadNamePrefix("wf-");
        // 复用项目已有的 MDC 装饰器：不挂这一行，工作流日志的 traceId 全是 "-"
        executor.setTaskDecorator(new TraceMdcTaskDecorator());
        // 池满时由调用线程执行：形成背压，不静默丢任务
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.CallerRunsPolicy());
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(30);
        executor.initialize();
        return executor;
    }
}