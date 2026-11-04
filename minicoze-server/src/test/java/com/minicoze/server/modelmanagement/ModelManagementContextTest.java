package com.minicoze.server.modelmanagement;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;

import com.minicoze.server.modelmanagement.controller.ModelConfigController;
import com.minicoze.server.modelmanagement.controller.ModelProviderController;
import com.minicoze.server.modelmanagement.service.ApiKeyCryptoService;
import com.minicoze.server.modelmanagement.service.ModelConfigService;
import com.minicoze.server.modelmanagement.service.ModelGatewayService;
import com.minicoze.server.modelmanagement.service.ModelProviderService;

/**
 * 装配自检：整个 Spring 上下文能起来，模型管理模块的 Bean 都被正确注入。
 *
 * <p><b>不连库</b>：关掉 Flyway，Hikari 的 {@code initialization-fail-timeout=-1} 让连接池在启动期不建连。
 * 因此这条用例能在没有 PostgreSQL 的机器上跑，专门抓"加了 Bean 但少了依赖 / 循环依赖 /
 * Mapper 代理创建失败"这类只在启动时才暴露的问题。
 */
@SpringBootTest(properties = {
        "spring.flyway.enabled=false",
        // 内部通道令牌：未配置会让 StartupConfigValidator fail-fast
        "minicoze.internal.token=context-test-internal-token-0123456789abcdef",
        // API Key 主密钥：未配置会让 ApiKeyCryptoServiceImpl 构造器抛异常
        "minicoze.model.api-key.aes-key=MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=",
        "minicoze.security.enabled=false"
})
class ModelManagementContextTest {

    @Autowired
    private ApplicationContext context;

    @Autowired
    private ModelProviderService modelProviderService;

    @Autowired
    private ModelConfigService modelConfigService;

    @Autowired
    private ModelGatewayService modelGatewayService;

    @Autowired
    private ApiKeyCryptoService apiKeyCryptoService;

    @Test
    @DisplayName("上下文可启动，模块内 Service / Controller 全部装配成功")
    void shouldWireAllBeans() {
        assertThat(context.getBean(ModelProviderController.class)).isNotNull();
        assertThat(context.getBean(ModelConfigController.class)).isNotNull();

        assertThat(modelProviderService).isNotNull();
        assertThat(modelConfigService).isNotNull();
        assertThat(modelGatewayService).isNotNull();
        assertThat(apiKeyCryptoService).isNotNull();
    }

    @Test
    @DisplayName("两个 Mapper 代理都已注册（XML 语句可绑定）")
    void shouldRegisterMapperProxies() {
        assertThat(context.getBeansOfType(
                com.minicoze.server.modelmanagement.mapper.ModelProviderMapper.class)).hasSize(1);
        assertThat(context.getBeansOfType(
                com.minicoze.server.modelmanagement.mapper.ModelConfigMapper.class)).hasSize(1);
    }
}
