package com.minicoze.server.agent.vo;

import java.time.OffsetDateTime;

import com.fasterxml.jackson.annotation.JsonFormat;

public record PublishAgentVO(String agentId, String versionId, Integer versionNo, String status,
                             @JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ssXXX") OffsetDateTime publishedAt,
                             String revision) {

    public PublishAgentVO(String agentId, String versionId, Integer versionNo, String status,
            OffsetDateTime publishedAt) {
        this(agentId, versionId, versionNo, status, publishedAt, null);
    }
}
