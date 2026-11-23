package com.minicoze.server.knowledge.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/** 检索命中项；score = 1 - cosine_distance，按 score 降序（distance 升序）。 */
@Schema(description = "检索命中")
public record HitVO(
        @Schema(description = "切片 ID（字符串雪花）") String chunkId,
        @Schema(description = "切片内容") String content,
        @Schema(description = "文档 ID（字符串雪花）") String documentId,
        @Schema(description = "文档名") String documentName,
        @Schema(description = "知识库 ID（字符串雪花）") String kbId,
        @Schema(description = "知识库名") String kbName,
        @Schema(description = "起始页（PDF 才有，其它格式为 null）") Integer pageStart,
        @Schema(description = "结束页（PDF 才有，其它格式为 null）") Integer pageEnd,
        @Schema(description = "相似度（1 - distance）；词法独占候选为 0") double score,
        @Schema(description = "混合融合分；null = 未启用混合检索（α=0）") Double fusedScore,
        @Schema(description = "词法分；null = 未启用混合检索（α=0）") Double lexicalScore,
        @Schema(description = "RRF 名次融合分（跨向量空间才有）；单空间为 null") Double rrfScore) {

    /** 未启用混合检索时的命中项（fusedScore / lexicalScore / rrfScore 为 null） */
    public HitVO(String chunkId, String content, String documentId, String documentName,
                 String kbId, String kbName, Integer pageStart, Integer pageEnd, double score) {
        this(chunkId, content, documentId, documentName, kbId, kbName, pageStart, pageEnd,
                score, null, null, null);
    }

    /** 带混合检索分、未跨空间融合的命中项（rrfScore 为 null） */
    public HitVO(String chunkId, String content, String documentId, String documentName,
                 String kbId, String kbName, Integer pageStart, Integer pageEnd, double score,
                 Double fusedScore, Double lexicalScore) {
        this(chunkId, content, documentId, documentName, kbId, kbName, pageStart, pageEnd,
                score, fusedScore, lexicalScore, null);
    }

    /** 带 RRF 分的副本（跨向量空间融合后回填） */
    public HitVO withRrfScore(Double rrfScore) {
        return new HitVO(chunkId, content, documentId, documentName, kbId, kbName,
                pageStart, pageEnd, score, fusedScore, lexicalScore, rrfScore);
    }
}