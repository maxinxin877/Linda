package com.minicoze.server.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@Schema(description = "创建插件请求体")
public class CreatePluginRequestDTO {

    @Schema(description = "插件名称", example = "天气查询", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotBlank(message = "name 不能为空")
    @Size(max = 50, message = "name 长度不能超过 50")
    private String name;

    @Schema(description = "插件编码，全局唯一", example = "weather", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotBlank(message = "code 不能为空")
    @Size(max = 64, message = "code 长度不能超过 64")
    private String code;

    @Schema(description = "插件描述", example = "查询指定城市天气")
    @Size(max = 500, message = "description 长度不能超过 500")
    private String description;

    @Schema(description = "图标 URL")
    private String icon;

    // ===== getter / setter =====
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getCode() { return code; }
    public void setCode(String code) { this.code = code; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public String getIcon() { return icon; }
    public void setIcon(String icon) { this.icon = icon; }
}