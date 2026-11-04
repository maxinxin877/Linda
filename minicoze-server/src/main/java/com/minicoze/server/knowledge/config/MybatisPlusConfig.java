package com.minicoze.server.knowledge.config;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * MyBatis-Plus 分页插件。
 *
 * <p>没有该插件时 selectPage 不会拼 LIMIT，会把全表读进内存。
 * 分页上限锁 100，与平台分页约定（pageSize max 100）一致。
 *
 * <p>⚠️ 临时：本类本属基础层 {@code config/}，暂寄在 RAG 模块下。
 * 按 review/15 §5.1 C3，插件是全局生效的（挂在所有 Mapper 上），长期应迁到基础层 {@code config/}
 * —— 但那要动知识库以外的代码，需与基础层统一排期后再迁，本轮不动。
 */
@Configuration
public class MybatisPlusConfig {

    @Bean
    public MybatisPlusInterceptor mybatisPlusInterceptor() {
        MybatisPlusInterceptor interceptor = new MybatisPlusInterceptor();
        PaginationInnerInterceptor pagination = new PaginationInnerInterceptor(DbType.POSTGRE_SQL);
        pagination.setMaxLimit(100L);
        interceptor.addInnerInterceptor(pagination);
        return interceptor;
    }
}