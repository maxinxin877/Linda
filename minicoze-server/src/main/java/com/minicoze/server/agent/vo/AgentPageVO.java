package com.minicoze.server.agent.vo;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Agent 分页结果")
public record AgentPageVO(
        List<AgentListItemVO> items,
        long total,
        int page,
        int pageSize) {
}
