package com.minicoze.server.agent.dto;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
public record AgentConfigQueryDTO(@NotBlank @Pattern(regexp="^[1-9]\\d{0,18}$") String agentId, @NotNull Boolean isPreview) {}
