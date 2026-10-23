package com.minicoze.server.plugin.vo;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "插件工具信息")
public record PluginToolVO(
        @Schema(description = "工具 ID")
        @JsonSerialize(using = ToStringSerializer.class)
        Long id,

        @Schema(description = "所属插件 ID")
        @JsonSerialize(using = ToStringSerializer.class)
        Long pluginId,

        @Schema(description = "工具名称")
        String name,

        @Schema(description = "工具编码")
        String code,

        @Schema(description = "工具描述")
        String description,

        @Schema(description = "输入参数")
        JsonNode parameters,

        @Schema(description = "输出参数")
        JsonNode outputSchema,

        @Schema(description = "状态")
        String status
) {}