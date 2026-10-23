package com.minicoze.server.mock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.servlet.Filter;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.boot.autoconfigure.flyway.FlywayAutoConfiguration;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration;
import com.minicoze.server.common.GlobalExceptionHandler;
import com.minicoze.server.config.InternalTokenProperties;
import com.minicoze.server.config.SecurityConfig;
import com.minicoze.server.security.JwtTokenProvider;
import com.minicoze.server.security.RestAccessDeniedHandler;
import com.minicoze.server.security.RestAuthenticationEntryPoint;

/**
 * mock 的<b>鉴权隔离</b>测试：mock 路径免鉴权，其余路径的鉴权行为<b>完全不变</b>。
 *
 * <p>这是 mock 包的<b>安全红线</b>：{@code /mock-model-service/**} 必须 permitAll
 * （本地联调没有令牌），但基础链不能因此被放松——普通业务接口仍然必须带 JWT。
 * 之前这条只写在注释里，没有任何断言兜着。
 *
 * <p><b>为什么不起完整 Spring 上下文</b>：完整上下文要连 Postgres（Testcontainers），
 * 本机没 Docker 跑不了。这里用一个<b>最小 Web 上下文</b>：只装配
 * 基础 {@code SecurityConfig} + mock 的 {@code MockSecurityConfig} + mock 控制器，
 * 并排除数据源/Flyway/MyBatis 自动配置，因此<b>不需要 Docker</b>。
 */
@SpringBootTest(
        classes = MockSecurityIsolationTest.MinimalWebApp.class,
        webEnvironment = SpringBootTest.WebEnvironment.MOCK,
        properties = {
                "minicoze.mock.model-service.enabled=true",
                "minicoze.app-env=test",
                "minicoze.security.enabled=true"
        })
@DisplayName("Mock 鉴权隔离")
class MockSecurityIsolationTest {

    @Autowired
    private WebApplicationContext context;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        // 手工挂上 springSecurityFilterChain：只跑一次安全链，行为与容器里一致
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class))
                .build();
    }

    @Test
    @DisplayName("mock 路径：没有 Authorization 头也能访问（permitAll）")
    void mockPathIsPermitAll() throws Exception {
        mvc.perform(get("/mock-model-service/model-configs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.list.length()").value(4));
    }

    @Test
    @DisplayName("普通受保护路径：没有令牌仍然 401（基础链未被 mock 放松）")
    void protectedPathStillRequiresJwt() throws Exception {
        mvc.perform(get("/api/knowledge-bases"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(40100));
    }

    @Test
    @DisplayName("生产环境启用 mock → 拒绝启动（fail-fast）")
    void prodEnvironmentRefusesToStart() {
        assertThatThrownBy(() -> MockSecurityConfig.guardEnvironment("prod", new String[0]))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("生产环境禁止启用模型管理 mock");
        // 激活的 profile 指向 prod 同样拒绝
        assertThatThrownBy(() -> MockSecurityConfig.guardEnvironment("dev", new String[]{"prod"}))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("生产环境禁止启用模型管理 mock");
    }

    @Test
    @DisplayName("非本地环境（staging）启用 mock → 启动但打 WARN 告警")
    void sharedEnvironmentOnlyWarns() {
        ch.qos.logback.classic.Logger logger =
                (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(MockSecurityConfig.class);
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender =
                new ch.qos.logback.core.read.ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            MockSecurityConfig.guardEnvironment("staging", new String[]{"staging"});
        } finally {
            logger.detachAppender(appender);
        }
        assertThat(appender.list)
                .anyMatch(event -> event.getLevel() == ch.qos.logback.classic.Level.WARN
                        && event.getFormattedMessage().contains("非本地环境"));
    }

    @Test
    @DisplayName("本地环境（dev/test）启用 mock → 不告警不报错")
    void localEnvironmentIsSilent() {
        MockSecurityConfig.guardEnvironment("dev", new String[0]);
        MockSecurityConfig.guardEnvironment("test", new String[]{"test"});
    }

    /**
     * 最小 Web 应用：只装配 mock 与基础鉴权链，<b>不引入数据源</b>（因此不需要 Docker）。
     */
    @SpringBootConfiguration
    @EnableAutoConfiguration(exclude = {
            DataSourceAutoConfiguration.class,
            FlywayAutoConfiguration.class,
            MybatisPlusAutoConfiguration.class,
            UserDetailsServiceAutoConfiguration.class
    })
    @Import({
            SecurityConfig.class,
            MockSecurityConfig.class,
            MockModelServiceController.class,
            GlobalExceptionHandler.class,
            JwtTokenProvider.class,
            RestAccessDeniedHandler.class,
            RestAuthenticationEntryPoint.class,
            InternalTokenProperties.class
    })
    static class MinimalWebApp {
    }
}
