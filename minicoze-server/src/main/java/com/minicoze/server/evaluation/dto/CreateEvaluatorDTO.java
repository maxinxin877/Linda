package com.minicoze.server.evaluation.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.Map;

/**
 * 创建评估器请求体。
 *
 * <p>{@code config} 的结构随 {@code type} 变化，这里不建强类型 record：
 * 两种类型字段完全不同，强类型要么写两个 DTO 再按 type 分派（controller 变复杂），
 * 要么写一个大而全的类（一半字段永远为空）。
 * 落地前的校验在 {@code EvaluatorConfigValidator} 里集中做，报错信息能说得更具体。
 */
public record CreateEvaluatorDTO(
        @NotBlank(message = "名称不能为空")
        @Size(max = 64, message = "名称最多 64 字符")
        String name,

        @NotBlank(message = "type 不能为空")
        @Pattern(regexp = "model|code", message = "只能是 model 或 code")
        String type,

        @Size(max = 500, message = "说明最多 500 字符")
        String description,

        @NotNull(message = "config 不能为空")
        Map<String, Object> config
) {
}
