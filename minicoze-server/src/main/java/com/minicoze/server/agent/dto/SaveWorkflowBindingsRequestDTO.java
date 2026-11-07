package com.minicoze.server.agent.dto;
import java.util.List; import java.util.Map; 
import jakarta.validation.Valid; 
import jakarta.validation.constraints.*;
public record SaveWorkflowBindingsRequestDTO(@NotNull List<@Valid Item> items) {
    public record Item(
            @NotBlank @Pattern(regexp = "^[1-9]\\d{0,18}$") String workflowId,
            Boolean enabled,
            Map<String, Object> configJson) {}
}
