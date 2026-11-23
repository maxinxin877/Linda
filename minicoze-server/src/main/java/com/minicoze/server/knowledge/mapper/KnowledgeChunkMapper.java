package com.minicoze.server.knowledge.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.minicoze.server.knowledge.entity.KnowledgeChunkEntity;
import java.util.List;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/** knowledge_chunk 持久层（纯注解，无 XML）。 */
public interface KnowledgeChunkMapper extends BaseMapper<KnowledgeChunkEntity> {

    @Update("UPDATE knowledge_chunk SET deleted_at = CURRENT_TIMESTAMP, updated_at = CURRENT_TIMESTAMP "
            + "WHERE document_id = #{docId} AND deleted_at IS NULL")
    int softDeleteByDocument(@Param("docId") Long docId);

    @Update("UPDATE knowledge_chunk SET deleted_at = CURRENT_TIMESTAMP, updated_at = CURRENT_TIMESTAMP "
            + "WHERE kb_id = #{kbId} AND deleted_at IS NULL")
    int softDeleteByKb(@Param("kbId") Long kbId);

    /** reparse 用：先物理删旧 chunk（调用前必须已清 chunk_vector） */
    @Delete("DELETE FROM knowledge_chunk WHERE document_id = #{docId}")
    int physicalDeleteByDocument(@Param("docId") Long docId);

    /**
     * 软删本次运行插入的 chunk（失败清理用）。
     * <p>按 id 精确删：按 document_id 软删会连带删掉并发 Job 已写好的切片。
     * 调用前必须已清掉对应 chunk_vector。
     */
    @Update({"<script>",
            "UPDATE knowledge_chunk SET deleted_at = CURRENT_TIMESTAMP, updated_at = CURRENT_TIMESTAMP",
            "WHERE deleted_at IS NULL AND id IN",
            "<foreach collection='chunkIds' item='id' open='(' separator=',' close=')'>#{id}</foreach>",
            "</script>"})
    int softDeleteByChunkIds(@Param("chunkIds") List<Long> chunkIds);

    // ===== 切片写接口（新增 / 编辑 / 删除 / 启停） =====

    /**
     * 软删单个切片。
     *
     * <p>🔴 只软删、不物理删：knowledge_chunk 的软删列参与唯一索引
     * {@code uq_chunk_doc_ord_active}（WHERE deleted_at IS NULL），
     * 物理删会留下「序号空洞」并与 reparse 的物理删语义混淆。
     */
    @Update("UPDATE knowledge_chunk SET deleted_at = CURRENT_TIMESTAMP, updated_at = CURRENT_TIMESTAMP "
            + "WHERE id = #{chunkId} AND deleted_at IS NULL")
    int softDeleteById(@Param("chunkId") Long chunkId);

    /**
     * 历史最大 chunk_ord（<b>含已软删</b>）+1 作为新切片序号。
     *
     * <p>刻意包含已软删行：新序号单调递增，不复用旧序号 ——
     * 软删行虽然不占唯一索引，但复用序号会让「切片 #N」在界面上跳来跳去，
     * 用户对不上自己删过的是哪一条。
     */
    @Select("SELECT COALESCE(MAX(chunk_ord), -1) FROM knowledge_chunk WHERE document_id = #{docId}")
    int maxChunkOrd(@Param("docId") Long docId);

    /** 活跃切片数（文档 total_chunks 重算用） */
    @Select("SELECT COUNT(*) FROM knowledge_chunk WHERE document_id = #{docId} AND deleted_at IS NULL")
    long countActiveByDocument(@Param("docId") Long docId);

    /** 与切片列表的 document_id + 未软删 + chunk_ord 升序口径一致。 */
    @Select("SELECT COUNT(*) FROM knowledge_chunk "
            + "WHERE document_id = #{docId} AND deleted_at IS NULL AND chunk_ord < #{chunkOrd}")
    long countActiveBeforeOrd(@Param("docId") Long docId, @Param("chunkOrd") int chunkOrd);

    /** 活跃切片字符数之和（文档 total_chars 重算用） */
    @Select("SELECT COALESCE(SUM(char_count), 0) FROM knowledge_chunk "
            + "WHERE document_id = #{docId} AND deleted_at IS NULL")
    long sumActiveCharsByDocument(@Param("docId") Long docId);
}
