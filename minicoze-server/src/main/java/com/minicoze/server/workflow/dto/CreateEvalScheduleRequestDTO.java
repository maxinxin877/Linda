package com.minicoze.server.workflow.dto;

/**
 * 新建评测定时配置。
 *
 * @param datasetId       评测集 id（必填）
 * @param name            备注名，可空
 * @param intervalMinutes 多久跑一次（分钟，下限 5，上限 10080 即一周）
 * @param maxFailures     失败即停阈值，可空表示不中止
 */
public record CreateEvalScheduleRequestDTO(
        String datasetId,
        String name,
        Integer intervalMinutes,
        Integer maxFailures) {
}
