package com.minicoze.server.plugin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/**
 * 启用 / 停用请求体，插件与工具共用。
 *
 * <p>为什么不复用 PUT 接口顺带改状态：状态是"在列表里可见 / 可被调用"的运营开关，
 * 前端是一个开关控件，点一下就该生效；走 PUT 会把整份表单一起提交，
 * 用户只想停用却被要求先通过名称校验，体验和语义都不对。
 */
@Schema(description = "启用 / 停用请求体")
public class UpdateStatusRequestDTO {

    /** 取值与 ck_plugin_status / ck_tool_status 两条 CHECK 约束一致 */
    @Schema(description = "目标状态：active / disabled", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotBlank(message = "status 不能为空")
    @Pattern(regexp = "active|disabled", message = "status 只能是 active 或 disabled")
    private String status;

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
}
