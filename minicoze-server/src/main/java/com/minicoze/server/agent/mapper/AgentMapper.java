package com.minicoze.server.agent.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import java.util.List;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.minicoze.server.agent.entity.AgentEntity;

@Mapper
public interface AgentMapper extends BaseMapper<AgentEntity> {
    @Update("UPDATE agent SET published_version_id=#{versionId}, status='PUBLISHED', "
            + "revision=revision+1, updated_at=CURRENT_TIMESTAMP WHERE id=#{agentId} "
            + "AND created_by=#{userId} AND deleted_at IS NULL AND revision=#{revision}")
    int publish(
            @Param("userId") Long userId,
            @Param("agentId") Long agentId,
            @Param("versionId") Long versionId,
            @Param("revision") Long revision);
    @Select("SELECT * FROM agent WHERE id = #{agentId} AND deleted_at IS NULL")
    AgentEntity selectActiveById(@Param("agentId") Long agentId);

    @Update("UPDATE agent SET revision = revision + 1, updated_at = CURRENT_TIMESTAMP "
            + "WHERE id = #{agentId} AND created_by = #{userId} "
            + "AND deleted_at IS NULL AND revision = #{revision}")
    int bumpRevision(@Param("userId") Long userId, @Param("agentId") Long agentId, @Param("revision") Long revision);

    @Update("UPDATE agent SET name = #{name}, description = #{description}, "
            + "avatar_url = #{avatarUrl}, revision = revision + 1, "
            + "updated_at = CURRENT_TIMESTAMP WHERE id = #{agentId} "
            + "AND created_by = #{userId} AND deleted_at IS NULL "
            + "AND revision = #{revision}")
    int updateBasics(@Param("userId") Long userId, @Param("agentId") Long agentId,
                     @Param("revision") Long revision, @Param("name") String name,
                     @Param("description") String description, @Param("avatarUrl") String avatarUrl);

    @Select("SELECT * FROM agent WHERE id = #{agentId} AND created_by = #{userId} AND deleted_at IS NULL")
    AgentEntity selectOwnedActive(@Param("userId") Long userId, @Param("agentId") Long agentId);

    @Update("UPDATE agent SET deleted_at = CURRENT_TIMESTAMP, "
            + "updated_at = CURRENT_TIMESTAMP WHERE id = #{agentId} "
            + "AND created_by = #{userId} AND deleted_at IS NULL")
    int softDeleteOwned(@Param("userId") Long userId, @Param("agentId") Long agentId);

    @Select("""
            <script>
            SELECT * FROM agent
            WHERE created_by = #{userId} AND deleted_at IS NULL
            <if test="status != null and status != ''">AND status = #{status}</if>
            <if test="name != null and name != ''">AND name ILIKE CONCAT('%', #{name}, '%')</if>
            ORDER BY updated_at DESC NULLS LAST, id DESC
            LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<AgentEntity> selectPageByOwner(@Param("userId") Long userId,
                                        @Param("status") String status,
                                        @Param("name") String name,
                                        @Param("limit") int limit,
                                        @Param("offset") long offset);

    @Select("""
            <script>
            SELECT COUNT(*) FROM agent
            WHERE created_by = #{userId} AND deleted_at IS NULL
            <if test="status != null and status != ''">AND status = #{status}</if>
            <if test="name != null and name != ''">AND name ILIKE CONCAT('%', #{name}, '%')</if>
            </script>
            """)
    long countByOwner(@Param("userId") Long userId,
                      @Param("status") String status,
                      @Param("name") String name);
}
