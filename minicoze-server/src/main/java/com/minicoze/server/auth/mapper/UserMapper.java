package com.minicoze.server.auth.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.minicoze.server.auth.entity.User;

/**
 * 用户持久层。
 */
@Mapper
public interface UserMapper extends BaseMapper<User> {

    @Select("SELECT * FROM \"user\" WHERE username = #{username} LIMIT 1")
    User selectByUsername(@Param("username") String username);

    @Select("SELECT * FROM \"user\" WHERE email = #{email} LIMIT 1")
    User selectByEmail(@Param("email") String email);

    @Select("SELECT * FROM \"user\" WHERE provider = #{provider} AND oauth_id = #{oauthId} LIMIT 1")
    User selectByOAuth(@Param("provider") String provider, @Param("oauthId") String oauthId);
}
