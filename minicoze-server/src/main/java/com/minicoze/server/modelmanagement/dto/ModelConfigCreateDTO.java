package com.minicoze.server.modelmanagement.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** 新增模型配置入参 */
public record ModelConfigCreateDTO(

        @Schema(description = "服务商编码，须命中 model_provider.code 且 status=active", example = "deepseek")
        @NotBlank(message = "providerCode 不能为空")
        @Size(max = 50, message = "providerCode 最长 50 字符")
        String providerCode,

        @Schema(description = "展示名，同一创建人下唯一", example = "DeepSeek 生产环境")
        @NotBlank(message = "模型名称不能为空")
        @Size(max = 100, message = "模型名称最长 100 字符")
        String name,

        @Schema(description = "实际调用模型标识", example = "deepseek-chat")
        @NotBlank(message = "modelName 不能为空")
        @Size(max = 100, message = "modelName 最长 100 字符")
        String modelName,

        @Schema(description = "模型类型：chat 对话 / embedding 向量 / vision 视觉理解 / video 视频生成 / rerank 重排，默认 chat",
                example = "chat")
        @Pattern(regexp = "^$|^(chat|embedding|vision|video|rerank)$",
                message = "modelType 只能是 chat、embedding、vision、video 或 rerank")
        String modelType,

        @Schema(description = "向量维度；modelType=embedding 时必填且 >0；chat / vision / video / rerank 必须为空",
                example = "1024")
        Integer embeddingDim,

        @Schema(description = "该模型支持的向量维度档位（CSV，如 256,512,1024,2048）；modelType=embedding 时可选，不填 = 只支持 embeddingDim", example = "256,512,1024,2048")
        @Size(max = 255, message = "embeddingDims 最长 255 字符")
        String embeddingDims,

        @Schema(description = "覆盖服务商默认地址；为空则继承", example = "https://api.deepseek.com/v1")
        @Size(max = 255, message = "baseUrl 最长 255 字符")
        String baseUrl,

        @Schema(description = "明文 API Key，长度 8~512，字符集 A-Za-z0-9._-；服务端加密入库、永不回显",
                example = "sk-xxxxxxxxxxxxxxxxxxxxxxxx")
        @NotBlank(message = "apiKey 不能为空")
        @Size(min = 8, max = 512, message = "apiKey 长度须为 8~512")
        @Pattern(regexp = "^[A-Za-z0-9._-]+$", message = "apiKey 只能包含字母、数字、下划线、连字符、小数点")
        String apiKey,

        @Schema(description = "备注")
        @Size(max = 500, message = "备注最长 500 字符")
        String remark) {
}
