package com.minicoze.server.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Contact;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.info.License;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Knife4j / OpenAPI 3 文档配置（分组、扫描包、UI 路径与开关见 application.yml）。
 * <p>访问入口（context-path=/api）：Knife4j UI {@code /api/doc.html}、OpenAPI JSON {@code /api/v3/api-docs}。
 * <p>仅描述文档元信息，不涉及任何业务逻辑。
 */
@Configuration
public class Knife4jConfig {

    @Value("${minicoze.app-env:dev}")
    private String appEnv;

    /** 文档基本信息；接口分组由 springdoc.group-configs 定义 */
    @Bean
    public OpenAPI minicozeOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("miniCoze 后端接口文档")
                        .description("骨架阶段：仅健康检查与占位接口，不含用户/权限/智能体/工作流等业务逻辑。"
                                + "当前环境 APP_ENV=" + appEnv)
                        .version("0.1.0")
                        .contact(new Contact().name("minicoze"))
                        .license(new License().name("Internal Use Only")));
    }
}
