package com.minicoze.server.agent.dto;
import jakarta.validation.constraints.NotNull;
public record PublishAgentRequestDTO(@NotNull(message = "revision 不能为空") Long revision) {}
