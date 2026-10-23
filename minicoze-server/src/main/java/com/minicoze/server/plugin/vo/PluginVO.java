package com.minicoze.server.plugin.vo;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDateTime;

@Schema(description = "插件列表项")
public record PluginVO(
        @Schema(description = "插件 ID")
        @JsonSerialize(using = ToStringSerializer.class)
        Long id,

        @Schema(description = "插件名称")
        String name,

        @Schema(description = "插件编码")
        String code,

        @Schema(description = "插件描述")
        String description,

        @Schema(description = "图标 URL")
        String icon,

        @Schema(description = "类型")
        String type,

        @Schema(description = "状态")
        String status,

        @Schema(description = "创建时间")
        LocalDateTime createdAt
) {}