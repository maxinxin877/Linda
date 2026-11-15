package com.minicoze.server.workflow.service.engine;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import org.springframework.stereotype.Component;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Component
public class NodeExecutorFactory {
    private final Map<String, NodeExecutor> executorMap;

    public NodeExecutorFactory(List<NodeExecutor> executors) {
        this.executorMap = executors.stream()
                .collect(Collectors.toMap(NodeExecutor::getType, Function.identity()));
    }

    /**
     * 按节点类型取执行器。
     *
     * <p>不支持的类型是**用户画布配错**（脏数据/前端传了未实现的 type），
     * 不是服务端故障：抛 {@link BusinessException}（40000）才能被
     * GlobalExceptionHandler 翻译成可读业务错误写进 run_node；
     * 裸 RuntimeException 会被兜底成 50000「服务内部错误」，
     * 让人误以为引擎崩了，也把画布数据问题掩盖成服务问题。
     */
    public NodeExecutor getExecutor(String type) {
        NodeExecutor executor = executorMap.get(type);
        if (executor == null) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "不支持的节点类型: " + type + "，已注册类型: " + executorMap.keySet());
        }
        return executor;
    }
}