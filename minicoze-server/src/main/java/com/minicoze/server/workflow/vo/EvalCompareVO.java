package com.minicoze.server.workflow.vo;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 两次评测批次的对比结果。
 *
 * <p>为什么按用例逐条列而不是只给总数：总数只说明「这次比上次差」，
 * 说不出「哪几条从通过变失败」。回归排查要的是后者，前者只能用来排序。
 *
 * <p>为什么 compare 只比「同一评测集」的两次批次：跨集对比没有意义
 * （用例都不同），而且会让调用方误以为能横向比较不同工作流的质量。
 *
 * @param base  基准批次（旧的一次）
 * @param target 目标批次（新的一次）
 * @param delta 目标减基准的差值，正数表示目标更大
 * @param cases 逐条用例的差异
 * @param regressed 由通过变失败的条数（回归数，最该关注）
 * @param fixed 由失败变通过的条数
 */
public record EvalCompareVO(
        RunBrief base,
        RunBrief target,
        Delta delta,
        List<CaseDiff> cases,
        int regressed,
        int fixed) {

    /**
     * 批次的摘要信息：只带对比需要的字段，不带逐条结果。
     */
    public record RunBrief(
            String evalRunId,
            String datasetId,
            String targetType,
            Integer workflowVersion,
            String status,
            int total,
            int passed,
            int failed,
            int skipped,
            double passRate,
            long totalTokens,
            LocalDateTime startedAt,
            LocalDateTime endedAt) {
    }

    /**
     * 目标批次减基准批次的差值。
     *
     * <p>通过率用小数（0.6667）而不是百分比字符串，避免前端各自决定保留几位。
     */
    public record Delta(
            int passed,
            int failed,
            int skipped,
            double passRate,
            long totalTokens) {
    }

    /**
     * 单条用例的差异。
     *
     * @param change       regressed / fixed / unchanged / onlyInBase / onlyInTarget
     * @param basePassed   基准批次是否通过；onlyInTarget 时为 null
     * @param targetPassed 目标批次是否通过；onlyInBase 时为 null
     */
    public record CaseDiff(
            String caseId,
            String caseName,
            String change,
            String baseStatus,
            String targetStatus,
            Boolean basePassed,
            Boolean targetPassed,
            Integer baseDurationMs,
            Integer targetDurationMs,
            Long baseTokens,
            Long targetTokens,
            String baseError,
            String targetError) {
    }
}
