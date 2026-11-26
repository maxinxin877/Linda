package com.minicoze.server.plugin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 修改插件请求体。
 *
 * <p>刻意没有 {@code code}：plugin.code 是工具全名 {@code pluginCode__toolCode}
 * 的前半段，Agent 绑定时就已经把它下发给 Python 与工作流引擎了。一旦允许修改，
 * 所有已绑定的 Agent 会在下一次对话时拼出一个「注册表里不存在」的工具名，
 * 报错还指向"工具未注册"，排查起来远比禁止修改麻烦。
 * 要换 code 只能新建一个插件再迁移。
 *
 * <p>语义是全量覆盖（PUT）：{@code description} / {@code icon} 传 null 就是清空，
 * 不做「null 表示不修改」的区分 —— 后者会让前端无法表达"把这个描述删掉"。
 */
@Schema(description = "修改插件请求体")
public class UpdatePluginRequestDTO {

    @Schema(description = "插件名称", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotBlank(message = "name 不能为空")
    @Size(max = 50, message = "name 长度不能超过 50")
    private String name;

    @Schema(description = "插件描述，传空表示清空")
    @Size(max = 500, message = "description 长度不能超过 500")
    private String description;

    /**
     * 图标。DDL 是 VARCHAR(255)，但 V1.6.9 之后放宽到能存 base64 data URL，
     * 所以这里限 100000 —— 太小会把用户上传的图标直接判成参数错误。
     */
    @Schema(description = "图标 URL 或 base64 data URL")
    @Size(max = 100000, message = "icon 过长")
    private String icon;

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public String getIcon() { return icon; }
    public void setIcon(String icon) { this.icon = icon; }
}
