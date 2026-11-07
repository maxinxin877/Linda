package com.minicoze.server.knowledge.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.minicoze.server.knowledge.entity.KnowledgeBaseEntity;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * knowledge_base 持久层（纯注解，无 XML）。
 * document_count 只允许原子 UPDATE 维护，禁止读改写。
 */
public interface KnowledgeBaseMapper extends BaseMapper<KnowledgeBaseEntity> {

    @Update("UPDATE knowledge_base SET document_count = document_count + 1, updated_at = CURRENT_TIMESTAMP "
            + "WHERE id = #{kbId} AND deleted_at IS NULL")
    int incrementDocumentCount(@Param("kbId") Long kbId);

    @Update("UPDATE knowledge_base SET document_count = GREATEST(document_count - 1, 0), updated_at = CURRENT_TIMESTAMP "
            + "WHERE id = #{kbId} AND deleted_at IS NULL")
    int decrementDocumentCount(@Param("kbId") Long kbId);

    /** lower(name) + deleted_at IS NULL 判重；excludeId 用于改名时排除自身 */
    @Select({"<script>",
            "SELECT COUNT(*) FROM knowledge_base",
            "WHERE lower(name) = lower(#{name}) AND deleted_at IS NULL",
            "<if test='excludeId != null'>AND id &lt;&gt; #{excludeId}</if>",
            "</script>"})
    long countActiveByName(@Param("name") String name, @Param("excludeId") Long excludeId);

    @Update("UPDATE knowledge_base SET deleted_at = CURRENT_TIMESTAMP, deleted_by = #{userId}, updated_at = CURRENT_TIMESTAMP "
            + "WHERE id = #{kbId} AND deleted_at IS NULL")
    int softDelete(@Param("kbId") Long kbId, @Param("userId") Long userId);

    /**
     * 2.6 启用/停用知识库。
     *
     * <p>只改 {@code status} 与 {@code updated_at}：不动向量、不动文档、不动绑定。
     * 停用后运行时检索会被 {@code ChunkVectorMapper} 的 {@code kb.status = 'ACTIVE'} 过滤掉，
     * 库内数据原样保留，重新启用即可恢复召回。
     */
    @Update("UPDATE knowledge_base SET status = #{status}, updated_at = CURRENT_TIMESTAMP "
            + "WHERE id = #{kbId} AND deleted_at IS NULL")
    int updateStatus(@Param("kbId") Long kbId, @Param("status") String status);
}