package com.minicoze.server.agent.vo;

import java.math.BigDecimal;
import java.util.Map;

/** 一次运行使用的、与 Agent 发布版本绑定的资源参数。 */
public record AgentBindingSnapshotVO(
        String resourceType,
        String resourceId,
        String resourceVersion,
        Boolean enabled,
        Integer sortOrder,
        Integer topK,
        BigDecimal scoreThreshold,
        Map<String, Object> configJson) {
}
