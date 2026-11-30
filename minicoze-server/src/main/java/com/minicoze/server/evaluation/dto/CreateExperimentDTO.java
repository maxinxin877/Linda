package com.minicoze.server.evaluation.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 发起实验请求体：评测集 + 评测对象（智能体）+ 若干评估器。
 *
 * <p>ID 用 String 接收（雪花 ID 19 位，超 JS 安全整数），
 * 解析成 Long 时非数字要报 40000 而不是 50000。
 */
public record CreateExperimentDTO(
        @NotBlank(message = "datasetId 不能为空")
        String datasetId,

        @NotBlank(message = "agentId 不能为空")
        String agentId,

        String publishedVersionId,

        String caseId,

        @NotEmpty(message = "至少选择一个评估器")
        List<String> evaluatorIds,

        @Size(max = 128, message = "实验名称最多 128 字符")
        String name
) {
    public CreateExperimentDTO(String datasetId, String agentId, List<String> evaluatorIds, String name) {
        this(datasetId, agentId, null, null, evaluatorIds, name);
    }
}
