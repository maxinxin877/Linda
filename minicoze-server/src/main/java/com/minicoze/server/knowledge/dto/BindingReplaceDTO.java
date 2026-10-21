package com.minicoze.server.knowledge.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.List;

/** 2.13 PUT 全量覆盖入参：不在 items 中的旧绑定软删；空数组 = 全清。 */
@Schema(description = "全量覆盖挂库入参")
public record BindingReplaceDTO(
        @Schema(description = "目标绑定列表，空数组表示清空全部绑定")
        @NotNull @Valid List<BindingItemDTO> items) {
}