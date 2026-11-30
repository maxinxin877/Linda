package com.minicoze.server.plugin.dto;

import com.fasterxml.jackson.databind.JsonNode;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

@Schema(description = "创建插件工具请求体")
public class CreatePluginToolRequestDTO {
    @Schema(description = "工具名称", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotBlank(message = "name 不能为空")
    @Size(max = 50)
    private String name;

    @Schema(description = "工具编码", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotBlank(message = "code 不能为空")
    @Size(max = 64)
    private String code;

    @Schema(description = "工具描述", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotBlank(message = "description 不能为空")
    @Size(max = 1000)
    private String description;

    @Schema(description = "输入参数 JSON Schema", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull(message = "parameters 不能为空")
    private JsonNode parameters;

    @Schema(description = "输出参数 JSON Schema")
    private JsonNode outputSchema;

    /**
     * 工具类型：builtin / http，不传按 builtin 处理。
     *
     * <p>为什么用字符串而不是枚举：MyBatis-Plus 与 Jackson 对枚举的序列化策略
     * 各有一套（name / toString / @JsonValue），DTO 用枚举就得两处都配好；
     * 而这里只有两个值且必须与数据库 CHECK 约束逐字一致，字符串最不容易错位。
     *
     * <p>取值合法性不放在注解上，交给 {@code PluginServiceImpl#addTool} 判断：
     * 非法 type 要和 code 白名单、httpConfig 缺失一起给出同一句可读的原因，
     * 拆到注解里会变成"参数不合法"这种用户看不懂的报错。
     */
    @Schema(description = "工具类型：builtin（内置实现）/ http（自定义 HTTP），默认 builtin")
    private String type;

    /**
     * 自定义 HTTP 工具的请求配置，type=http 时必填。
     *
     * <p>结构：{@code url / method / headers / timeoutMs / queryParams / bodyParams}。
     * 这里用 JsonNode 承载而不是再定义一个嵌套 DTO，理由和 parameters 一样：
     * 它整体是一份"工具定义"，校验规则集中在 Service 里成段可读；
     * 拆成嵌套类后 @Valid 的报错路径（httpConfig.headers[0].value 之类）
     * 反而不便于前端定位，而前端本来就是按这个结构整块提交的。
     */
    @Schema(description = "HTTP 请求配置，type=http 时必填")
    private JsonNode httpConfig;

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getCode() { return code; }
    public void setCode(String code) { this.code = code; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public JsonNode getParameters() { return parameters; }
    public void setParameters(JsonNode parameters) { this.parameters = parameters; }
    public JsonNode getOutputSchema() { return outputSchema; }
    public void setOutputSchema(JsonNode outputSchema) { this.outputSchema = outputSchema; }
    public String getType() { return type; }
    public void setType(String type) { this.type = type; }
    public JsonNode getHttpConfig() { return httpConfig; }
    public void setHttpConfig(JsonNode httpConfig) { this.httpConfig = httpConfig; }
}
