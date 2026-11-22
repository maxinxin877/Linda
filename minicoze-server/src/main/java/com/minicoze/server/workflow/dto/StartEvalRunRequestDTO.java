package com.minicoze.server.workflow.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 启动一次批量评测。
 *
 * maxFailures 是刹车：批量跑动辄几十条、每条都可能烧 token，一旦画布改坏了，
 * 让它在第 3 条就停下，比跑完 30 条再看结果要省钱得多；其余用例记 skipped 并写 haltedReason。
 */
public record StartEvalRunRequestDTO(
        @Schema(description = "连续失败多少条就中止，0 或空表示不中止") Integer maxFailures
) {}
