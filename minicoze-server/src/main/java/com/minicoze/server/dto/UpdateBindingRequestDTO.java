package com.minicoze.server.dto;

import com.fasterxml.jackson.databind.JsonNode;
import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "更新工作流绑定请求体")
public class UpdateBindingRequestDTO {

    @Schema(description = "是否启用")
    private Boolean enabled;

    @Schema(description = "绑定配置(JSON对象)")
    private JsonNode configJson;

    // ===== getter / setter =====
    public Boolean getEnabled() { return enabled; }
    public void setEnabled(Boolean enabled) { this.enabled = enabled; }

    public JsonNode getConfigJson() { return configJson; }
    public void setConfigJson(JsonNode configJson) { this.configJson = configJson; }
}