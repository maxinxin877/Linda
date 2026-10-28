package com.minicoze.server.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import com.minicoze.server.conversation.service.AgentInfoProvider;
import com.minicoze.server.conversation.service.ModelConnectionProvider;
import com.minicoze.server.conversation.service.adapter.ModelConnectionAdapter;
import com.minicoze.server.modelmanagement.service.ModelGatewayService;
import com.minicoze.server.modelmanagement.vo.ModelCredentialsVO;

/**
 * {@link DevLlmConfig} 与队友实现共存性测试。
 *
 * <p>🔴 <b>防的是应用起不来</b>：{@code AgentConfigServiceImpl} 用
 * {@code ObjectProvider.getIfAvailable()} 取 {@link ModelConnectionProvider}。
 * Spring 的 {@code getIfAvailable()} 在<b>存在多个候选</b>时抛
 * {@code NoUniqueBeanDefinitionException}——这会让应用启动直接失败，
 * 而且报错信息指向 {@code AgentConfigServiceImpl}，离真正的冲突点（两个 Bean）
 * 很远，排查成本高。
 *
 * <p>🔴 <b>为什么必须用真实容器而不是 new</b>：{@code @ConditionalOnMissingBean}
 * 是<b>容器装配期</b>的条件，靠手工 new 出来的对象根本不会评估它。
 * 这类「条件装配」逻辑只有真跑一次 Spring 上下文才能验证——
 * 否则测试是假绿（本项目已踩过两次假绿，见 CLAUDE.md 的「防错测试」条目）。
 *
 * <p>🔴 <b>本类不需要 PG / Flyway</b>：{@code ApplicationContextRunner} 只装
 * 指定的 {@code @Configuration}，不加载整个 Spring Boot 上下文。
 */
class DevLlmConfigConditionalTest {

    /** 只注册 DevLlmConfig，不加载整个应用 */
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(DevLlmConfig.class)
            .withPropertyValues(
                    "minicoze.dev.llm.enabled=true",
                    "minicoze.dev.llm.base-url=https://dev.example.com/v1",
                    "minicoze.dev.llm.api-key=sk-dev-fake",
                    "minicoze.dev.llm.model-name=dev-model",
                    "minicoze.dev.llm.model-config-id=1");

    /** 假装是基础 D 的 Bean */
    private static ModelConnectionAdapter realAdapterBean() {
        ModelGatewayService gateway = modelConfigId -> new ModelCredentialsVO(
                String.valueOf(modelConfigId), "real-model",
                "https://api.real.com/v1", "sk-real");
        return new ModelConnectionAdapter(providerOf(gateway));
    }

    /** 极简 ObjectProvider：本类只验「Bean 装配条件」，不需要完整的 Spring 语义 */
    private static <T> org.springframework.beans.factory.ObjectProvider<T> providerOf(T value) {
        return new org.springframework.beans.factory.ObjectProvider<T>() {
            @Override
            public T getObject(Object... args) {
                return value;
            }

            @Override
            public T getObject() {
                return value;
            }

            @Override
            public T getIfAvailable() {
                return value;
            }

            @Override
            public T getIfUnique() {
                return value;
            }
        };
    }

    @Test
    @DisplayName("🔴 基础 D 适配器存在时，DevLlmConfig 的 ModelConnectionProvider 必须自动退场")
    void devProviderBacksOffWhenRealAdapterPresent() {
        runner.withBean("modelConnectionAdapter", ModelConnectionAdapter.class,
                        DevLlmConfigConditionalTest::realAdapterBean)
                .run(ctx -> {
                    // 关键断言：容器里必须只有一个 ModelConnectionProvider。
                    // 两个就会让 getIfAvailable() 抛 NoUniqueBeanDefinitionException。
                    assertEquals(1, ctx.getBeansOfType(ModelConnectionProvider.class).size(),
                            "容器里出现了多个 ModelConnectionProvider，启动时会抛 "
                                    + "NoUniqueBeanDefinitionException，实际有："
                                    + ctx.getBeansOfType(ModelConnectionProvider.class).keySet());

                    ModelConnectionProvider only =
                            ctx.getBean(ModelConnectionProvider.class);
                    assertTrue(only instanceof ModelConnectionAdapter,
                            "存在的应是基础 D 的适配器，而不是 DevLlmConfig 的假实现，实际是："
                                    + only.getClass().getName());

                    // getIfAvailable 不抛异常，就是 AgentConfigServiceImpl 真正取 Bean 的方式
                    ModelConnectionProvider viaProvider =
                            ctx.getBeanProvider(ModelConnectionProvider.class).getIfAvailable();
                    assertNotNull(viaProvider);
                    // 拿到的必须是真适配器给的凭据，不是配置项里的假值
                    assertEquals("sk-real", viaProvider.get(1L).apiKey(),
                            "应走基础 D，而不是 dev 配置里的 sk-dev-fake");
                });
    }

    @Test
    @DisplayName("没有真适配器时，dev 实现正常兜底（不至于没模型可用）")
    void devProviderStillWorksWhenAlone() {
        runner.run(ctx -> {
            ModelConnectionProvider provider =
                    ctx.getBeanProvider(ModelConnectionProvider.class).getIfAvailable();
            assertNotNull(provider, "单独存在时 dev 实现应正常装配");
            assertEquals("sk-dev-fake", provider.get(1L).apiKey(),
                    "应使用配置项里的 dev 假 key");
            assertEquals("dev-model", provider.get(1L).modelName());
        });
    }

    @Test
    @DisplayName("开关关闭时两个 Bean 都不装配（不污染真实环境）")
    void nothingLoadedWhenDisabled() {
        new ApplicationContextRunner()
                .withUserConfiguration(DevLlmConfig.class)
                .withPropertyValues("minicoze.dev.llm.enabled=false")
                .run(ctx -> assertTrue(
                        ctx.getBeansOfType(ModelConnectionProvider.class).isEmpty(),
                        "开关关闭时不该有任何 ModelConnectionProvider"));
    }

    @Test
    @DisplayName("🔴 核心 A 的 AgentInfoProvider 存在时，dev 的 AgentInfo 也自动退场")
    void devAgentInfoProviderBacksOff() {
        devAgentInfoProviderBacksOffAssertion();
    }

    /** 单独抽方法：lambda 里抛断言异常时堆栈更清楚 */
    private void devAgentInfoProviderBacksOffAssertion() {
        // 核心 A 的真实实现（这里只给个最小桩，验证的只是「会不会退场」）。
        // 🔴 不能写成 lambda：AgentInfoProvider 有 find(agentId, isPreview) 两个参数，
        //    不是函数式接口。DevLlmConfig 的注释里也记过这个坑。
        AgentInfoProvider realA = new AgentInfoProvider() {
            @Override
            public com.minicoze.server.common.model.agent.AgentInfo find(
                    Long agentId, boolean isPreview) {
                return null;
            }
        };

        runner.withBean("agentInfoProvider", AgentInfoProvider.class, () -> realA)
                .run(ctx -> {
                    assertEquals(1, ctx.getBeansOfType(AgentInfoProvider.class).size(),
                            "容器里出现了多个 AgentInfoProvider，启动时会抛 "
                                    + "NoUniqueBeanDefinitionException，实际有："
                                    + ctx.getBeansOfType(AgentInfoProvider.class).keySet());
                    assertTrue(ctx.getBean(AgentInfoProvider.class) == realA,
                            "存在的应是核心 A 的实现，而不是 dev 的假实现");
                });
    }
}