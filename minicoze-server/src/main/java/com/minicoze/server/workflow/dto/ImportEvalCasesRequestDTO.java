package com.minicoze.server.workflow.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/**
 * 批量导入用例。
 *
 * 为什么单独的接口：手工一条条建 30 条用例没人愿意做，实际用法是从 Excel/JSON 里
 * 一次贴进来。整批要么全成功要么全失败（先校验再落库），避免「导了一半」之后
 * 分不清哪些是重复导入的。
 */
public record ImportEvalCasesRequestDTO(
        @Schema(description = "用例列表") List<CreateEvalCaseRequestDTO> cases
) {}
