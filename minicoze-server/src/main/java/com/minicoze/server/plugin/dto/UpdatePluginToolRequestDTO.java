package com.minicoze.server.plugin.dto;

import com.fasterxml.jackson.databind.JsonNode;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * 修改工具请求体。
 *
 * <p>刻意没有 {@code code} 与 {@code type}：
 * - code 被 eval_dataset.tool_code、workflow 节点定义、plugin_invocation 三类数据
 * 按字符串引用，改了等于把历史记录和已配置的工作流全部指向一个不存在的工具；
 * - type 决定"走内置实现还是走 HTTP 配置"，改它等于换了一个工具，
 * 应该删掉重建，而不是在编辑里悄悄替换执行路径。
 *
 * <p>httpConfig 的 headers 语义是"空值表示不修改"：详情接口回显的是掩码
 * （{@code ******}），前端编辑时不回填明文，因此空串必须被理解为保留原值，
 * 否则用户改个超时就会把自己的 API Key 覆盖成空。
 */
@Schema(description = "修改工具请求体")
public class UpdatePluginToolRequestDTO {

    @Schema(description = "工具名称", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotBlank(message = "name 不能为空")
    @Size(max = 50)
    private String name;

    @Schema(description = "工具描述", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotBlank(message = "description 不能为空")
    @Size(max = 1000)
    private String description;

    @Schema(description = "输入参数 JSON Schema", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull(message = "parameters 不能为空")
    private JsonNode parameters;

    @Schema(description = "输出参数 JSON Schema")
    private JsonNode outputSchema;

    @Schema(description = "HTTP 请求配置；仅 http 类型工具需要，与创建时同结构")
    private JsonNode httpConfig;

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public JsonNode getParameters() { return parameters; }
    public void setParameters(JsonNode parameters) { this.parameters = parameters; }
    public JsonNode getOutputSchema() { return outputSchema; }
    public void setOutputSchema(JsonNode outputSchema) { this.outputSchema = outputSchema; }
    public JsonNode getHttpConfig() { return httpConfig; }
    public void setHttpConfig(JsonNode httpConfig) { this.httpConfig = httpConfig; }
}
