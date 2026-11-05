package com.minicoze.server.workflow.service.engine;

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

    public NodeExecutor getExecutor(String type) {
        NodeExecutor executor = executorMap.get(type);
        if (executor == null) {
            throw new RuntimeException("不支持的节点类型: " + type);
        }
        return executor;
    }
}