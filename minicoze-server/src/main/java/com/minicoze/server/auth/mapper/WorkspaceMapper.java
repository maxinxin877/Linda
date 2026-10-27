package com.minicoze.server.auth.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.minicoze.server.auth.entity.Workspace;

/**
 * 个人空间持久层。
 */
@Mapper
public interface WorkspaceMapper extends BaseMapper<Workspace> {

    @Select("SELECT * FROM workspace WHERE user_id = #{userId} LIMIT 1")
    Workspace selectByUserId(@Param("userId") Long userId);
}
