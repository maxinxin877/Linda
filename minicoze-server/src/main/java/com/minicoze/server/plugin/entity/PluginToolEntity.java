package com.minicoze.server.plugin.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.databind.JsonNode;
import com.minicoze.server.common.mybatis.JsonNodeTypeHandler;
import java.time.LocalDateTime;

@TableName(value = "plugin_tool", autoResultMap = true)
public class PluginToolEntity {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long pluginId;
    private String code;
    private String name;
    private String description;

    @TableField(typeHandler = JsonNodeTypeHandler.class)
    private JsonNode parameters;

    /**
     * 输出参数。
     *
     * updateStrategy = ALWAYS 是为了让编辑接口能清空这一列：默认 NOT_NULL 策略
     * 会跳过 null 字段，用户删掉输出声明后旧 schema 会一直留在库里，
     * 表现为"保存成功了但没变"。
     */
    @TableField(typeHandler = JsonNodeTypeHandler.class, updateStrategy = FieldStrategy.ALWAYS)
    private JsonNode outputSchema;

    /**
     * 工具类型：builtin / http。
     *
     * 不能用 httpConfig 是否为空来判断类型：内置工具的配置恒为 null，
     * 而"HTTP 工具还没填配置"也是 null，两者会被混成同一状态。
     */
    private String type;

    /**
     * HTTP 工具的请求配置，仅 type=http 时有值。
     *
     * 落库前 headers 里的 value 已加密（见 PluginServiceImpl.encryptHttpConfig），
     * 明文只允许出现在发往 Python 执行器的那一次请求里。直接把本字段下发给
     * 下游会把密文当 API Key 用，必须走 decrypt 那一层。
     */
    @TableField(typeHandler = JsonNodeTypeHandler.class)
    private JsonNode httpConfig;

    private String status;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    private LocalDateTime deletedAt;

    // ===== getter / setter =====
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public Long getPluginId() { return pluginId; }
    public void setPluginId(Long pluginId) { this.pluginId = pluginId; }

    public String getCode() { return code; }
    public void setCode(String code) { this.code = code; }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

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

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }

    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }

    public LocalDateTime getDeletedAt() { return deletedAt; }
    public void setDeletedAt(LocalDateTime deletedAt) { this.deletedAt = deletedAt; }
}
