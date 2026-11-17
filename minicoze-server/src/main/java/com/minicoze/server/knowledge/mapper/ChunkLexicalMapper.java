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
     * @param kbId  知识库 ID
     * @param terms 已转义的检索词
     * @param limit 候选上限
     * @return 候选行（chunkId / content / hitCount）
     */
    @Select({"<script>",
            "WITH terms(term) AS (VALUES",
            "  <foreach collection='terms' item='t' separator=','>",
            "    (#{t})",
            "  </foreach>",
            ")",
            "SELECT c.id AS chunkId,",
            "  (SELECT count(*) FROM terms WHERE c.content ILIKE '%' || term || '%') AS hitCount",
            "FROM knowledge_chunk c",
            "WHERE c.kb_id = #{kbId} AND c.deleted_at IS NULL AND c.enabled = TRUE",
            "  AND EXISTS (SELECT 1 FROM terms WHERE c.content ILIKE '%' || term || '%')",
            "GROUP BY c.id, c.content",
            "ORDER BY hitCount DESC, c.chunk_ord ASC",
            "LIMIT #{limit}",
            "</script>"})
    List<LexicalRow> search(@Param("kbId") Long kbId,
                            @Param("terms") List<String> terms,
                            @Param("limit") int limit);

    /**
     * 词法候选行。
     *
     * 只回 chunkId 与命中词数：词法分 = 命中词数 / 检索词总数，
     * 不需要把候选正文拉回内存（200 条 × 千字 = 200 KB/库/查询）。
     */
    class LexicalRow {
        private Long chunkId;
        private Integer hitCount;

        public Long getChunkId() { return chunkId; }
        public void setChunkId(Long chunkId) { this.chunkId = chunkId; }
        public Integer getHitCount() { return hitCount; }
        public void setHitCount(Integer hitCount) { this.hitCount = hitCount; }
    }
}
