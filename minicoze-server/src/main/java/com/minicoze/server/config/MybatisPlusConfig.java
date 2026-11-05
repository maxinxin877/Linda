package com.minicoze.server.config;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * MyBatis-Plus 全局插件配置。
 *
 * <p>不注册分页插件时，{@code selectPage} 不会拼 LIMIT，会把整表查出来，
 * 且 {@code total} 恒为 0。
 *
 * <p>🔴 <b>全工程只能存在一个 {@code MybatisPlusInterceptor} Bean</b>：
 * 它会被自动装配进唯一的 {@code SqlSessionFactory}，再建一个会让分页插件注册两次，
 * 导致 SQL 重复拼 LIMIT 或启动异常。
 *
 * <p>👉 <b>后续要注册别的插件（乐观锁、防全表更新等），请追加到本类
 * {@link #mybatisPlusInterceptor()} 方法里，不要另建配置类。</b>
 *
 */
@Configuration
public class MybatisPlusConfig {

    @Bean
    public MybatisPlusInterceptor mybatisPlusInterceptor() {
        MybatisPlusInterceptor interceptor = new MybatisPlusInterceptor();

        PaginationInnerInterceptor pagination = new PaginationInnerInterceptor(DbType.POSTGRE_SQL);
        // 全局单页上限，与接口文档 §1.5「pageSize 上限 100，硬校验」一致
        pagination.setMaxLimit(100L);
        interceptor.addInnerInterceptor(pagination);

        return interceptor;
    }
}
