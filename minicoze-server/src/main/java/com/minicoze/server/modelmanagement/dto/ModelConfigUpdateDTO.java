package com.minicoze.server.modelmanagement.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * 更新模型配置入参：全部可选，只更新传入字段。
 *
 * <p>🔴 <b>{@code modelType} / {@code embeddingDim} 只做「变更检测」，不参与更新</b>：
 * 类型与维度是核心 B 的冻结契约（写入后改维度只能重建整个知识库），
 * 规则是「删除后重建」（docs/13 D13）。前端把当前值原样回传不会报错，
 * 一旦传了不同的值 → {@code 40000} 并提示删除后重建，**绝不静默改掉**。
 *
 * <p>{@code providerCode} 同理：只用于「禁止跨服务商迁移」的检测。
 */
public record ModelConfigUpdateDTO(

        @Schema(description = "展示名，改则重新校验唯一性")
        @Size(max = 100, message = "模型名称最长 100 字符")
        String name,

        @Schema(description = "实际调用模型标识")
        @Size(max = 100, message = "modelName 最长 100 字符")
        String modelName,

        @Schema(description = "覆盖服务商默认地址；传空串表示清除（回到继承）")
        @Size(max = 255, message = "baseUrl 最长 255 字符")
        String baseUrl,

        @Schema(description = "新明文 API Key；不传或传空表示保持原 Key 不变")
        @Pattern(regexp = "^$|^[A-Za-z0-9._-]{8,512}$",
                message = "apiKey 长度须为 8~512，且只能包含字母、数字、下划线、连字符、小数点")
        String apiKey,

        @Schema(description = "备注")
        @Size(max = 500, message = "备注最长 500 字符")
        String remark,

        @Schema(description = "不可修改；传入不同值返回 40000")
        String providerCode,

        @Schema(description = "不可修改（删除后重建）；传入不同值返回 40000",
                example = "chat")
        @Pattern(regexp = "^$|^(chat|embedding|vision|video|rerank)$",
                message = "modelType 只能是 chat、embedding、vision、video 或 rerank")
        String modelType,

        @Schema(description = "不可修改（删除后重建）；传入不同值返回 40000",
                example = "1024")
        Integer embeddingDim,

        @Schema(description = "该模型支持的向量维度档位（CSV）；可修改 —— 只影响未来新建库的可选范围，不影响已建库（库维度已冻结）", example = "256,512,1024,2048")
        @Size(max = 255, message = "embeddingDims 最长 255 字符")
        String embeddingDims) {
}
