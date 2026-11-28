package com.minicoze.server.workflow.dto;

import com.fasterxml.jackson.databind.JsonNode;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

@Schema(description = "执行工作流请求体")
public class RunWorkflowRequestDTO {

    @Schema(description = "工作流 ID", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotBlank(message = "workflowId 不能为空")
    private String workflowId;
    private Integer versionNo;

    @Schema(description = "Agent ID")
    private String agentId;

    @Schema(description = "配对 tool_call/tool_result")
    private String toolCallId;

    @Schema(description = "关联对话消息 ID")
    private String messageId;

    @Schema(description = "入参 JSON", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull(message = "inputParams 不能为空")
    private JsonNode inputParams;

    // ===== getter / setter =====
    public String getWorkflowId() { return workflowId; }
    public void setWorkflowId(String workflowId) { this.workflowId = workflowId; }
    public Integer getVersionNo() { return versionNo; }
    public void setVersionNo(Integer versionNo) { this.versionNo = versionNo; }
    public String getAgentId() { return agentId; }
    public void setAgentId(String agentId) { this.agentId = agentId; }
    public String getToolCallId() { return toolCallId; }
    public void setToolCallId(String toolCallId) { this.toolCallId = toolCallId; }
    public String getMessageId() { return messageId; }
    public void setMessageId(String messageId) { this.messageId = messageId; }
    public JsonNode getInputParams() { return inputParams; }
    public void setInputParams(JsonNode inputParams) { this.inputParams = inputParams; }
}
