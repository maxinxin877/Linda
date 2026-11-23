package com.minicoze.server.knowledge.mapper;

import java.util.List;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 词法预筛：按库捞候选切片。
 *
 * SQL 侧做两件事：
 * - 用 {@code ILIKE} 过滤出「命中任一检索词」的切片；
 * - 用命中词个数排序，取前 N 条 —— 排序确定，不会出现随机截断。
 *
 * 多字节模式的 ILIKE 不走 trigram 索引（实测），但本方案不依赖索引：
 * 过滤范围被 {@code kb_id} 限死，实测 5 000 行 × 10 词 = 1.1 ms。
 *
 * 字符串拼接用 {@code ||}，**不能用 {@code +}** —— PostgreSQL 里 {@code +} 不是文本拼接
 * （{@code 'a' + 'b'} 报 “operator is not unique: unknown + unknown”）。
 * 本项目的 JDBC URL 带 {@code stringtype=unspecified}，参数以 untyped 送入，
 * {@code ||} 能正常解析（已实测）。
 *
 * 检索词只绑定一次：{@code <foreach>} 只出现一处，词表先落成 CTE
 * （{@code WITH terms(term) AS (VALUES ...)}），过滤与计数都引用它。
 * 同一个参数名在两个 {@code <foreach>} 里重复绑定会报错。
 */
public interface ChunkLexicalMapper {

    /**
     * 词法候选。
     *
     * <p>扩召回后词法独占候选要能直接构命中项（文档名/页码/正文），JOIN 文档与库表回带字段；
     * 候选 ≤200 行，JOIN 成本可接受。口径与向量路一致：只召回 READY 文档、ACTIVE 库。
     *
     * @param kbId  知识库 ID
     * @param terms 已转义的检索词
     * @param limit 候选上限
     * @return 候选行（chunkId / 命中词数 / 正文 / 文档与库字段 / 页码）
     */
    @Select({"<script>",
            "WITH terms(term) AS (VALUES",
            "  <foreach collection='terms' item='t' separator=','>",
            "    (#{t})",
            "  </foreach>",
            ")",
            "SELECT c.id AS chunkId,",
            "  (SELECT count(*) FROM terms WHERE c.content ILIKE '%' || term || '%') AS hitCount,",
            "  c.content AS content,",
            "  c.page_start AS pageStart, c.page_end AS pageEnd,",
            "  d.id AS documentId, d.original_name AS documentName,",
            "  kb.id AS kbId, kb.name AS kbName",
            "FROM knowledge_chunk c",
            "JOIN knowledge_document d ON d.id = c.document_id",
            "JOIN knowledge_base kb ON kb.id = c.kb_id",
            "WHERE c.kb_id = #{kbId} AND c.deleted_at IS NULL AND c.enabled = TRUE",
            "  AND d.status = 'READY' AND d.deleted_at IS NULL",
            "  AND kb.status = 'ACTIVE' AND kb.deleted_at IS NULL",
            "  AND EXISTS (SELECT 1 FROM terms WHERE c.content ILIKE '%' || term || '%')",
            "ORDER BY hitCount DESC, c.chunk_ord ASC",
            "LIMIT #{limit}",
            "</script>"})
    List<LexicalRow> search(@Param("kbId") Long kbId,
                            @Param("terms") List<String> terms,
                            @Param("limit") int limit);

    /**
     * 词法候选行。
     *
     * 词法分 = 命中词数 / 检索词总数。扩召回后词法独占候选直接构命中项，
     * 正文与文档/库字段一并带回。
     */
    class LexicalRow {
        private Long chunkId;
        private Integer hitCount;
        private String content;
        private Integer pageStart;
        private Integer pageEnd;
        private Long documentId;
        private String documentName;
        private Long kbId;
        private String kbName;

        public Long getChunkId() { return chunkId; }
        public void setChunkId(Long chunkId) { this.chunkId = chunkId; }
        public Integer getHitCount() { return hitCount; }
        public void setHitCount(Integer hitCount) { this.hitCount = hitCount; }
        public String getContent() { return content; }
        public void setContent(String content) { this.content = content; }
        public Integer getPageStart() { return pageStart; }
        public void setPageStart(Integer pageStart) { this.pageStart = pageStart; }
        public Integer getPageEnd() { return pageEnd; }
        public void setPageEnd(Integer pageEnd) { this.pageEnd = pageEnd; }
        public Long getDocumentId() { return documentId; }
        public void setDocumentId(Long documentId) { this.documentId = documentId; }
        public String getDocumentName() { return documentName; }
        public void setDocumentName(String documentName) { this.documentName = documentName; }
        public Long getKbId() { return kbId; }
        public void setKbId(Long kbId) { this.kbId = kbId; }
        public String getKbName() { return kbName; }
        public void setKbName(String kbName) { this.kbName = kbName; }
    }
}
