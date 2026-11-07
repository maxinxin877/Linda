package com.minicoze.server.knowledge.mapper;

import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 2.7 知识库统计查询。
 *
 * <p>与 {@link KnowledgeBaseMapper} 分开放：这里查的是跨表聚合，
 * 与知识库头 CRUD 的单表操作不是一回事。
 */
public interface KbStatsMapper {

    /**
     * 文档维度统计：按 status 分组计数 + 解析字符数合计。
     *
     * <p>只统计未软删文档（{@code deleted_at IS NULL}）。
     */
    @Select("SELECT " +
            "COUNT(*)::int AS \"totalDocs\", " +
            "COALESCE(SUM(CASE WHEN status = 'READY' THEN 1 ELSE 0 END), 0)::int AS \"readyDocs\", " +
            "COALESCE(SUM(CASE WHEN status = 'FAILED' THEN 1 ELSE 0 END), 0)::int AS \"failedDocs\", " +
            "COALESCE(SUM(CASE WHEN status IN ('UPLOADED','PARSING','CHUNKING','EMBEDDING') THEN 1 ELSE 0 END), 0)::int AS \"processingDocs\", " +
            "COALESCE(SUM(total_chars), 0)::int AS \"totalParsedChars\" " +
            "FROM knowledge_document WHERE kb_id = #{kbId} AND deleted_at IS NULL")
    DocCountRow countDocs(@Param("kbId") Long kbId);

    /**
     * 切片与向量维度统计。
     *
     * <p>向量数按 {@code chunk_vector} 里真实存在的行计（软删切片会物理删向量，
     * 但仍在计数上以 {@code chunk_id IN (未软删切片)} 二次收敛）。
     */
    @Select("SELECT " +
            "COUNT(*)::int AS \"totalChunks\", " +
            "COALESCE(SUM(CASE WHEN c.enabled THEN 1 ELSE 0 END), 0)::int AS \"enabledChunks\", " +
            "COALESCE(SUM(c.char_count), 0)::int AS \"totalChunkChars\", " +
            "COUNT(v.chunk_id)::int AS \"totalVectors\" " +
            "FROM knowledge_chunk c " +
            "LEFT JOIN chunk_vector v ON v.chunk_id = c.id " +
            "WHERE c.kb_id = #{kbId} AND c.deleted_at IS NULL")
    ChunkCountRow countChunks(@Param("kbId") Long kbId);

    /** 文档维度计数行。 */
    class DocCountRow {
        private Integer totalDocs;
        private Integer readyDocs;
        private Integer failedDocs;
        private Integer processingDocs;
        private Integer totalParsedChars;

        public Integer getTotalDocs() { return totalDocs; }
        public void setTotalDocs(Integer v) { this.totalDocs = v; }
        public Integer getReadyDocs() { return readyDocs; }
        public void setReadyDocs(Integer v) { this.readyDocs = v; }
        public Integer getFailedDocs() { return failedDocs; }
        public void setFailedDocs(Integer v) { this.failedDocs = v; }
        public Integer getProcessingDocs() { return processingDocs; }
        public void setProcessingDocs(Integer v) { this.processingDocs = v; }
        public Integer getTotalParsedChars() { return totalParsedChars; }
        public void setTotalParsedChars(Integer v) { this.totalParsedChars = v; }
    }

    /** 切片与向量维度计数行。 */
    class ChunkCountRow {
        private Integer totalChunks;
        private Integer enabledChunks;
        private Integer totalChunkChars;
        private Integer totalVectors;

        public Integer getTotalChunks() { return totalChunks; }
        public void setTotalChunks(Integer v) { this.totalChunks = v; }
        public Integer getEnabledChunks() { return enabledChunks; }
        public void setEnabledChunks(Integer v) { this.enabledChunks = v; }
        public Integer getTotalChunkChars() { return totalChunkChars; }
        public void setTotalChunkChars(Integer v) { this.totalChunkChars = v; }
        public Integer getTotalVectors() { return totalVectors; }
        public void setTotalVectors(Integer v) { this.totalVectors = v; }
    }
}
