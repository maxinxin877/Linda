package com.minicoze.server.auth.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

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

    /**
     * 只取令牌版本号。认证过滤器每个请求都要比对 tv，走主键单列查询，
     * 避免为了一个数字把整行（含 BCrypt 摘要）读出来。
     */
    @Select("SELECT token_version FROM \"user\" WHERE id = #{id}")
    Long selectTokenVersionById(@Param("id") Long id);

    /** 轮换刷新令牌：记录本次下发的 jti，此前下发的刷新令牌随之全部失效 */
    @Update("UPDATE \"user\" SET refresh_jti = #{jti}, updated_at = CURRENT_TIMESTAMP WHERE id = #{id}")
    int updateRefreshJti(@Param("id") Long id, @Param("jti") String jti);

    /**
     * 吊销该用户全部已签发令牌：版本号自增 + 清空有效刷新令牌。
     *
     * <p>自增写在 SQL 里而不是「读出来 +1 再写回」，并发改密才不会丢更新；
     * {@code refresh_jti = NULL} 也只能这样写——{@code updateById} 默认忽略 null 字段，清不掉。
     */
    @Update("UPDATE \"user\" SET token_version = token_version + 1, refresh_jti = NULL, "
            + "updated_at = CURRENT_TIMESTAMP WHERE id = #{id}")
    int revokeTokens(@Param("id") Long id);
}
