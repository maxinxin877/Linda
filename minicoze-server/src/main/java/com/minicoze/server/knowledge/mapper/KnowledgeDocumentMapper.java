package com.minicoze.server.knowledge.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.minicoze.server.knowledge.entity.KnowledgeDocumentEntity;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/** knowledge_document 持久层（纯注解，无 XML）。 */
public interface KnowledgeDocumentMapper extends BaseMapper<KnowledgeDocumentEntity> {

    @Select("SELECT * FROM knowledge_document "
            + "WHERE kb_id = #{kbId} AND file_hash = #{fileHash} AND deleted_at IS NULL LIMIT 1")
    KnowledgeDocumentEntity findActiveByKbAndHash(@Param("kbId") Long kbId, @Param("fileHash") String fileHash);

    @Update("UPDATE knowledge_document SET deleted_at = CURRENT_TIMESTAMP, deleted_by = #{userId}, updated_at = CURRENT_TIMESTAMP "
            + "WHERE kb_id = #{kbId} AND deleted_at IS NULL")
    int softDeleteByKb(@Param("kbId") Long kbId, @Param("userId") Long userId);

    @Update("UPDATE knowledge_document SET deleted_at = CURRENT_TIMESTAMP, deleted_by = #{userId}, updated_at = CURRENT_TIMESTAMP "
            + "WHERE id = #{docId} AND deleted_at IS NULL")
    int softDeleteById(@Param("docId") Long docId, @Param("userId") Long userId);

    /** UPLOADED 长时间未迁移（登记后 Job 一直没起来） */
    @Select("SELECT * FROM knowledge_document "
            + "WHERE deleted_at IS NULL AND status = 'UPLOADED' AND updated_at < #{before}")
    List<KnowledgeDocumentEntity> selectStaleUploaded(@Param("before") LocalDateTime before);

    /** 在途状态超时（整个文档处理耗时超限） */
    @Select("SELECT * FROM knowledge_document "
            + "WHERE deleted_at IS NULL AND status IN ('PARSING', 'CHUNKING', 'EMBEDDING') "
            + "AND updated_at < #{before}")
    List<KnowledgeDocumentEntity> selectStaleProcessing(@Param("before") LocalDateTime before);
}