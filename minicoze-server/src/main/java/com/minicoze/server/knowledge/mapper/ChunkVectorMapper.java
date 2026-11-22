package com.minicoze.server.knowledge.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.minicoze.server.knowledge.entity.ChunkVectorEntity;
import java.util.List;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * chunk_vector 持久层（纯注解，无 XML）。
 *
 * <p>写入幂等：INSERT ... ON CONFLICT (chunk_id) DO NOTHING。
 * 向量以字符串 "[v1,v2,...]" 传入，SQL 内 CAST AS vector，避免自定义 TypeHandler。
 */
public interface ChunkVectorMapper extends BaseMapper<ChunkVectorEntity> {

    /**
     * 幂等写入向量。
     *
     * <p>dim 必填：列本身已放开维度约束（不限维度的 vector），pgvector 无法从列类型
     * 推断每行的维度，ANN 索引与检索过滤都靠这一列。
     */
    @Insert("INSERT INTO chunk_vector (chunk_id, dim, embedding) "
            + "VALUES (#{chunkId}, #{dim}, CAST(#{embedding} AS vector)) "
            + "ON CONFLICT (chunk_id) DO NOTHING")
    int insertIgnore(@Param("chunkId") Long chunkId,
                     @Param("dim") int dim,
                     @Param("embedding") String embedding);

    @Select("SELECT COUNT(*) FROM chunk_vector cv JOIN knowledge_chunk c ON c.id = cv.chunk_id "
            + "WHERE c.document_id = #{docId} AND c.deleted_at IS NULL")
    long countByDocument(@Param("docId") Long docId);

    @Delete("DELETE FROM chunk_vector cv USING knowledge_chunk c "
            + "WHERE cv.chunk_id = c.id AND c.document_id = #{docId}")
    int physicalDeleteByDocument(@Param("docId") Long docId);

    @Delete("DELETE FROM chunk_vector cv USING knowledge_chunk c "
            + "WHERE cv.chunk_id = c.id AND c.kb_id = #{kbId}")
    int physicalDeleteByKb(@Param("kbId") Long kbId);

    /**
     * 删单个切片的向量（编辑切片时用：旧向量必须先清，否则新旧向量共存，
     * 检索会拿旧向量命中过期内容）。
     */
    @Delete("DELETE FROM chunk_vector WHERE chunk_id = #{chunkId}")
    int physicalDeleteByChunkId(@Param("chunkId") Long chunkId);

    /**
     * 写入 / 覆盖向量（upsert）。
     *
     * <p>与 {@link #insertIgnore} 的区别：编辑切片时向量必须<b>被替换</b>，
     * insertIgnore 的 ON CONFLICT DO NOTHING 会保留旧向量 → 内容改了但检索仍按旧向量算分。
     */
    @Insert("INSERT INTO chunk_vector (chunk_id, dim, embedding) "
            + "VALUES (#{chunkId}, #{dim}, CAST(#{embedding} AS vector)) "
            + "ON CONFLICT (chunk_id) DO UPDATE SET dim = EXCLUDED.dim, embedding = EXCLUDED.embedding")
    int upsert(@Param("chunkId") Long chunkId,
               @Param("dim") int dim,
               @Param("embedding") String embedding);

    /**
     * 只删本次运行写入的向量（按 chunkId 精确删除）。
     * <p>不能按 document_id 删：并发/重跑场景下别的 Job 已写好的向量会被误删，
     * 导致文档状态 READY 但检索恒 0 命中（静默数据损坏）。
     */
    @Delete({"<script>",
            "DELETE FROM chunk_vector WHERE chunk_id IN",
            "<foreach collection='chunkIds' item='id' open='(' separator=',' close=')'>#{id}</foreach>",
            "</script>"})
    int physicalDeleteByChunkIds(@Param("chunkIds") List<Long> chunkIds);

    /**
     * 查某文档的切片及其向量状态（库级重建索引用）。
     *
     * 左连 chunk_vector：没有向量的切片 {@code vectorDim} 为 null；
     * 维度与库不符的切片 {@code vectorDim} 不等于库维度 —— 这两种都要重算。
     *
     * 一次查完而不是逐切片查：重建索引天然是全库规模的扫描，
     * N+1 会把一次重建拖成上万次往返。
     */
    @Select("SELECT c.id AS chunkId, c.content AS content, c.embed_content AS embedContent, "
            + "cv.dim AS vectorDim "
            + "FROM knowledge_chunk c LEFT JOIN chunk_vector cv ON cv.chunk_id = c.id "
            + "WHERE c.kb_id = #{kbId} AND c.document_id = #{docId} AND c.deleted_at IS NULL "
            + "ORDER BY c.chunk_ord")
    List<ChunkVectorStateRow> listChunkVectorStates(@Param("kbId") Long kbId,
                                                     @Param("docId") Long docId);

    /** 切片与其向量状态（仅重建索引用，不对外暴露）。 */
    class ChunkVectorStateRow {
        private Long chunkId;
        private String content;
        private String embedContent;
        private Integer vectorDim;

        public Long getChunkId() { return chunkId; }
        public void setChunkId(Long chunkId) { this.chunkId = chunkId; }
        public String getContent() { return content; }
        public void setContent(String content) { this.content = content; }
        public String getEmbedContent() { return embedContent; }
        public void setEmbedContent(String embedContent) { this.embedContent = embedContent; }
        public Integer getVectorDim() { return vectorDim; }
        public void setVectorDim(Integer vectorDim) { this.vectorDim = vectorDim; }
    }

    /**
     * pgvector 扩展版本（如 0.8.0）；未安装返回 null。
     * <p>用于判断能否开启 hnsw.iterative_scan：先查版本再开开关，避免在事务里执行一条
     * 可能失败的 SET（PostgreSQL 中事务内语句出错会让整个事务进入 aborted 状态）。
     */
    @Select("SELECT extversion FROM pg_extension WHERE extname = 'vector'")
    String pgvectorVersion();

    /**
     * 开 iterative_scan（事务级，依赖调用方 @Transactional）。
     * <p>只在 pgvector >= 0.8 时调用；过滤条件作用于 HNSW 扫描之后，
     * 低选择率（如 agent 绑定单库）不开启会丢 topK 召回。
     */
    @Select("SELECT set_config('hnsw.iterative_scan', 'relaxed_order', true)")
    String enableIterativeScan();

    /**
     * 检索：cosine + HNSW + 全过滤条件；传 agentId 才 JOIN 绑定。
     * kbIds 由调用方解析（必须非空），agentId 为 null 时不 JOIN、不按绑定过滤。
     *
     * <p>🔴 <b>dim 是硬要求</b>，调用方必须保证「本次查询涉及的库维度都相同」：
     * <ul>
     *   <li>{@code cv.dim = #{dim}} 过滤掉其它维度的行 —— 不加会报
     *       {@code different vector dimensions}，混合维度的库放一起查直接崩；</li>
     *   <li>{@code embedding::vector(${dim})} 里的维度必须与 ANN 索引表达式一致
     *       （索引建在表达式上，见 V1.1.3 迁移），否则退化成顺序扫描；</li>
     *   <li>dim 来自知识库冻结值（DB 里的 int），调用方须先校验 1..2000 再传入，
     *       {@code ${}} 是字符串替换，不能拼用户输入。</li>
     * </ul>
     */
    @Select({"<script>",
            "SELECT c.id AS chunkId, c.content AS content,",
            "       c.page_start AS pageStart, c.page_end AS pageEnd,",
            "       d.id AS documentId, d.original_name AS documentName,",
            "       kb.id AS kbId, kb.name AS kbName,",
            "       (cv.embedding::vector(${dim}) &lt;=&gt; CAST(#{queryVector} AS vector)) AS distance",
            "FROM chunk_vector cv",
            "JOIN knowledge_chunk c ON c.id = cv.chunk_id",
            "JOIN knowledge_document d ON d.id = c.document_id",
            "JOIN knowledge_base kb ON kb.id = c.kb_id",
            "<if test='agentId != null'>",
            "JOIN agent_kb_binding b ON b.knowledge_base_id = c.kb_id",
            "  AND b.agent_id = #{agentId} AND b.enabled = TRUE AND b.deleted_at IS NULL",
            "</if>",
            "WHERE (cv.embedding::vector(${dim}) &lt;=&gt; CAST(#{queryVector} AS vector)) "
            + "&lt; (1 - CAST(#{minScore} AS double precision))",
            "  AND cv.dim = #{dim}",
            "  AND c.enabled = TRUE",
            "  AND d.status = 'READY'",
            "  AND kb.status = 'ACTIVE' AND kb.deleted_at IS NULL",
            "  AND c.deleted_at IS NULL AND d.deleted_at IS NULL",
            "  AND c.kb_id IN",
            "<foreach collection='kbIds' item='id' open='(' separator=',' close=')'>#{id}</foreach>",
            "ORDER BY distance ASC",
            "LIMIT #{topK}",
            "</script>"})
    List<HitRow> search(@Param("queryVector") String queryVector,
                        @Param("kbIds") List<Long> kbIds,
                        @Param("agentId") Long agentId,
                        @Param("minScore") double minScore,
                        @Param("topK") int topK,
                        @Param("dim") int dim);

    /** 检索结果行（仅检索用，不对外暴露） */
    class HitRow {
        private Long chunkId;
        private String content;
        private Integer pageStart;
        private Integer pageEnd;
        private Long documentId;
        private String documentName;
        private Long kbId;
        private String kbName;
        private Double distance;

        public Long getChunkId() { return chunkId; }
        public void setChunkId(Long chunkId) { this.chunkId = chunkId; }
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
        public Double getDistance() { return distance; }
        public void setDistance(Double distance) { this.distance = distance; }
    }
}