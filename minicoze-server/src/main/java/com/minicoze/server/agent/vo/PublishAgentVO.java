package com.minicoze.server.agent.vo;
import java.time.LocalDateTime;
public record PublishAgentVO(
        String agentId,
        String versionId,
        Integer versionNo,
        String status,
        LocalDateTime publishedAt) {}
