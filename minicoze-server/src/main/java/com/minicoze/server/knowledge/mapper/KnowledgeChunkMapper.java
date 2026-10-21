package com.minicoze.server.knowledge.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.minicoze.server.knowledge.entity.KnowledgeChunkEntity;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Param;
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
}