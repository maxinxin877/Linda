package com.minicoze.server.workflow.dto;

import com.fasterxml.jackson.databind.JsonNode;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 发布工作流的请求体。
 *
 * <p>definition 允许为空：从编辑器点「发布」时，画布通常已经保存过，
 * 直接发布库里的草稿即可。传 definition 的场景是「画布刚改完还没保存就要上线」，
 * 此时以请求体为准，不动草稿 —— 免得发布动作顺手把用户没确认的改动写进草稿。
 */
public record PublishWorkflowRequestDTO(
        @Schema(description = "可选的画布定义；不传则发布已保存的草稿")
        JsonNode definition,

        @Schema(description = "发布说明，例如「修复退款分支判断」")
        String note
) {}
