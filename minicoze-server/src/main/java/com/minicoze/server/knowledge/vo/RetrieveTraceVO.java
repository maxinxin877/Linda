package com.minicoze.server.knowledge.vo;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 链路钻取用：一次知识库检索的明细。
 *
 * retrieve_trace 把 kb_ids / hit_chunk_ids 存成 JSON 数组文本（不是关联表），
 * 这里解析成字符串数组出参，省去前端再拆字符串；解析失败按空数组处理，
 * 因为历史数据可能是早期格式，不该让一条脏记录把整个链路详情打挂。
 *
 * returned_count 为 0 是正常结果（库里没命中），不是错误。
 */
@Schema(description = "链路中的一次知识库检索")
public record RetrieveTraceVO(

        @Schema(description = "检索记录 id") Long id,

        @Schema(description = "所属链路 id") String traceId,

        @Schema(description = "检索查询文本（改写后或原文）") String queryText,

        @Schema(description = "本次检索涉及的知识库 id 列表") List<String> kbIds,

        @Schema(description = "命中的切片 id 列表，按相似度降序") List<String> hitChunkIds,

        @Schema(description = "召回条数上限 topK", example = "5") Integer topK,

        @Schema(description = "相似度下限", example = "0.35") Float minScore,

        @Schema(description = "实际返回条数，0 表示未命中", example = "3") Integer returnedCount,

        @Schema(description = "最高相似度；未命中时为 null", example = "0.96") Float top1Score,

        @Schema(description = "检索耗时（整数毫秒）", example = "52") Integer latencyMs,

        @Schema(description = "记录时间，ISO-8601 带 +08:00") String createdAt) {
}