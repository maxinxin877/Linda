package com.minicoze.server.dto;

import com.fasterxml.jackson.databind.JsonNode;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;

@Schema(description = "Agent绑定工作流请求体")
public class BindWorkflowRequestDTO {

    @Schema(description = "Agent ID", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotBlank(message = "agentId 不能为空")
    private String agentId;

    @Schema(description = "工作流 ID", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotBlank(message = "workflowId 不能为空")
    private String workflowId;

    @Schema(description = "是否启用，默认 true")
    private Boolean enabled;

    @Schema(description = "绑定配置(JSON对象)")
    private JsonNode configJson;

    // ===== getter / setter =====
    public String getAgentId() { return agentId; }
    public void setAgentId(String agentId) { this.agentId = agentId; }

    public String getWorkflowId() { return workflowId; }
    public void setWorkflowId(String workflowId) { this.workflowId = workflowId; }

    public Boolean getEnabled() { return enabled; }
    public void setEnabled(Boolean enabled) { this.enabled = enabled; }

    public JsonNode getConfigJson() { return configJson; }
    public void setConfigJson(JsonNode configJson) { this.configJson = configJson; }
}