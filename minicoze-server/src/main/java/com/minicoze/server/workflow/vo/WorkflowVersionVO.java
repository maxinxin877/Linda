package com.minicoze.server.workflow.vo;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDateTime;

/**
 * 工作流发布版本列表项。
 *
 * 刻意不带 definition：列表接口给前端画下拉框用，一次拉十版画布会让响应体暴涨，
 * 需要看某一版的画布内容走 {@code GET /workflows/{id}/versions/{versionNo}}。
 */
public record WorkflowVersionVO(
        @Schema(description = "版本记录 ID")
        @JsonSerialize(using = ToStringSerializer.class)
        Long versionId,

        @Schema(description = "版本号，从 1 递增")
        Integer versionNo,

        @Schema(description = "发布说明")
        String publishNote,

        @Schema(description = "发布人")
        @JsonSerialize(using = ToStringSerializer.class)
        Long publishedBy,

        @Schema(description = "发布时间")
        LocalDateTime publishedAt,

        @Schema(description = "该版本的节点数量")
        Integer nodeCount
) {}
