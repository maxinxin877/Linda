package com.minicoze.server;

import org.mybatis.spring.annotation.MapperScan;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.core.env.Environment;

/**
 * minicoze-server 启动类。
 * <p>骨架期只搭框架：无用户/权限/智能体/工作流/插件/知识库/模型接入等业务逻辑。
 * <p>排除 {@link UserDetailsServiceAutoConfiguration}：本项目用 JWT 无状态鉴权、暂未接入用户体系，
 * 排除后不会再生成「Using generated security password」的内存用户。
 *
 * <p>{@link MapperScan} 显式声明 Mapper 扫描根包。MyBatis-Plus 的 starter
 * <b>不会自动扫描</b>（它只配数据源与分页插件），漏掉这行的话
 * {@code AgentTraceMapper} 注入会报 NoSuchBeanDefinition，且报错信息
 * 容易让人误以为是 MyBatis 依赖问题。
 */
@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
@MapperScan("com.minicoze.server.**.mapper")
@org.springframework.context.annotation.ComponentScan(
        basePackages = "com.minicoze.server",
        nameGenerator = org.springframework.beans.factory.support.BeanNameGenerator.class)
public class MinicozeServerApplication {

    private static final Logger log = LoggerFactory.getLogger(MinicozeServerApplication.class);

    public static void main(String[] args) {
        Environment env = SpringApplication.run(MinicozeServerApplication.class, args).getEnvironment();
        // 启动日志形如：[minicoze-server] env=dev port=8080
        log.info("[minicoze-server] env={} port={}",
                env.getProperty("minicoze.app-env", "dev"),
                env.getProperty("server.port", "8080"));
    }
}
