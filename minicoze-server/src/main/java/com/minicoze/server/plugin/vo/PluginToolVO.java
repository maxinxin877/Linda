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

        @Schema(description = "工具类型：builtin / http")
        String type,

        /**
         * HTTP 配置，header 的 value 已掩码。
         *
         * 出参里绝不能带明文密钥：这个接口是任何登录用户都能打的读接口，
         * 带明文等于把用户自己填的 API Key 广播出去。只回显字段名和"已配置"，
         * 前端用来展示与提示，不用于编辑回填。
         */
        @Schema(description = "HTTP 请求配置（headers 的值已掩码）")
        JsonNode httpConfig,

        @Schema(description = "状态")
        String status
) {}