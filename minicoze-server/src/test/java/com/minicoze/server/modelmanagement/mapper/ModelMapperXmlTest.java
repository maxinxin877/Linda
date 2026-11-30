package com.minicoze.server.modelmanagement.mapper;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.apache.ibatis.mapping.BoundSql;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;

/**
 * XML 绑定自检（docs/13 §16.1 T12）。
 *
 * <p><b>为什么不用 {@code @SpringBootTest}</b>：那需要真库 + Flyway。这里只 build
 * 一个 {@link SqlSessionFactory}（DataSource 不建连），就能验证三件最容易出错的事：
 * <ol>
 *   <li>XML 被扫描到（`classpath*:/mapper/**`）；</li>
 *   <li>`namespace` 与接口全限定名一致；</li>
 *   <li>每个 `<select id>` 都与接口方法名对得上（MyBatis 不会在启动时校验"接口方法没有语句"，
 *       只会在调用时抛 {@code Invalid bound statement}）。</li>
 * </ol>
 */
class ModelMapperXmlTest {

    private static final String PROVIDER_NS =
            "com.minicoze.server.modelmanagement.mapper.ModelProviderMapper.";
    private static final String CONFIG_NS =
            "com.minicoze.server.modelmanagement.mapper.ModelConfigMapper.";

    private static SqlSessionFactory sqlSessionFactory;

    @BeforeAll
    static void setUp() throws Exception {
        MybatisSqlSessionFactoryBean factory = new MybatisSqlSessionFactoryBean();
        // 只用于满足 SqlSessionFactory 的构造要求，本测试不会真正建连
        factory.setDataSource(new DriverManagerDataSource());

        Resource[] resources = new PathMatchingResourcePatternResolver()
                .getResources("classpath*:/mapper/modelmanagement/*.xml");
        assertThat(resources)
                .as("XML 必须落在 classpath:/mapper/modelmanagement/ 下，否则 mapper-locations 扫不到")
                .hasSize(2);
        factory.setMapperLocations(resources);

        sqlSessionFactory = factory.getObject();
        assertThat(sqlSessionFactory).isNotNull();
    }

    @Test
    @DisplayName("两个 XML 的 namespace 与全部 12 条语句都已注册")
    void shouldRegisterAllStatements() {
        var configuration = sqlSessionFactory.getConfiguration();

        List<String> statements = List.of(
                PROVIDER_NS + "selectAliveList",
                PROVIDER_NS + "selectAllAlive",
                PROVIDER_NS + "selectAliveById",
                PROVIDER_NS + "selectAliveByCode",
                PROVIDER_NS + "countByCodeIncludeDeleted",
                CONFIG_NS + "selectPage",
                CONFIG_NS + "countPage",
                CONFIG_NS + "selectAliveById",
                CONFIG_NS + "countAliveByProvider",
                CONFIG_NS + "countNameConflict",
                CONFIG_NS + "selectUsableByProviderAndModel",
                CONFIG_NS + "selectAliveByIds");

        for (String id : statements) {
            assertThat(configuration.hasStatement(id))
                    .as("缺少语句：%s（namespace 或方法名不一致）", id)
                    .isTrue();
        }
    }

    @Test
    @DisplayName("动态 SQL：列表默认带软删过滤，只有传了 status 才拼 status 条件")
    void shouldRenderDynamicSql() {
        var configuration = sqlSessionFactory.getConfiguration();
        MappedStatement statement = configuration.getMappedStatement(PROVIDER_NS + "selectAliveList");

        BoundSql withoutStatus = statement.getBoundSql(Map.of());
        assertThat(withoutStatus.getSql()).contains("deleted_at IS NULL");
        assertThat(withoutStatus.getSql()).doesNotContain("AND status =");

        BoundSql withStatus = statement.getBoundSql(Map.of("status", "active", "keyword", "deep"));
        assertThat(withStatus.getSql()).contains("AND status = ?");
        assertThat(withStatus.getSql()).contains("ILIKE");
    }

    @Test
    @DisplayName("重名检查只比未删除的行（与 V2.9.3 部分唯一索引同口径）")
    void countNameConflictShouldIgnoreSoftDeletedRows() {
        String sql = sqlSessionFactory.getConfiguration()
                .getMappedStatement(CONFIG_NS + "countNameConflict")
                .getBoundSql(Map.of("createdBy", 1L, "name", "deepseek", "excludeId", 0L))
                .getSql();

        assertThat(sql).startsWith("SELECT COUNT(1)");
        // 否定断言配对照：三条过滤都必须还在，只多出软删条件，避免把 where 删空也算通过
        assertThat(sql).contains("created_by = ?");
        assertThat(sql).contains("name = ?");
        assertThat(sql).contains("id != ?");
        assertThat(sql).contains("deleted_at IS NULL");
    }

    @Test
    @DisplayName("分页 SQL 必须有 LIMIT/OFFSET，计数 SQL 不能带排序")
    void shouldRenderPagingSql() {
        var configuration = sqlSessionFactory.getConfiguration();

        Map<String, Object> params = Map.of(
                "keyword", "deep", "providerCode", "deepseek", "status", "active",
                "onlyAvailable", true, "modelType", "chat", "limit", 20, "offset", 0L);

        String pageSql = configuration.getMappedStatement(CONFIG_NS + "selectPage")
                .getBoundSql(params).getSql();
        assertThat(pageSql).contains("LIMIT ? OFFSET ?");

        String countSql = configuration.getMappedStatement(CONFIG_NS + "countPage")
                .getBoundSql(params).getSql();
        assertThat(countSql).startsWith("SELECT COUNT(1)");
        assertThat(countSql).doesNotContain("ORDER BY");
    }
}
