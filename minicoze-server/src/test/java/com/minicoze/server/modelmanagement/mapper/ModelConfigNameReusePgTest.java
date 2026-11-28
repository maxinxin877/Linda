package com.minicoze.server.modelmanagement.mapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDateTime;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.annotation.Transactional;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.minicoze.server.modelmanagement.entity.ModelConfigEntity;

/**
 * 模型名「软删后可复用」的真实 PostgreSQL 集成测试（V2.9.3）。
 *
 * 防的是假绿：这个改动一半在 Flyway（部分唯一索引）、一半在 MyBatis XML（查重条件），
 * 纯 Mockito 单测把 mapper 换成桩，两半都测不到 —— 只改一边时单测仍然全绿，
 * 而用户点「创建」依旧报 44006。所以必须让两条 SQL 真的打到 PG 上：
 * <ol>
 *   <li>软删后 countNameConflict 归零，且插入不再撞唯一索引；</li>
 *   <li>对照：两个存活同名仍然被拦 —— 证明唯一性是「只放开软删行」而不是整个放开。</li>
 * </ol>
 *
 * 默认跳过，需显式开启（与 CoreEMapperPgTest 同样的取舍：默认测试不依赖外部状态）。
 * 本机跑法（在 minicoze-server 目录下，凭据取自根目录 .env.local）：
 *
 * RUN_PG_INTEGRATION_TEST=true mvn test -Dtest=ModelConfigNameReusePgTest
 *
 * 每个用例都包在 {@code @Transactional} 里并在结束时回滚，不污染开发库。
 */
@SpringBootTest
@Transactional
@EnabledIfEnvironmentVariable(named = "RUN_PG_INTEGRATION_TEST", matches = "true")
class ModelConfigNameReusePgTest {

    /** 刻意用一个不会与真实用户撞车的 id：created_by 是唯一键的一半 */
    private static final Long TEST_USER_ID = 990000000000009001L;
    private static final String NAME = "软删复用集成测试模型";

    @Autowired
    private ModelConfigMapper modelConfigMapper;

    @Test
    @DisplayName("软删后同名可重建：查重归零，插入不再撞唯一索引")
    void softDeletedNameCanBeReused() {
        ModelConfigEntity first = chatConfig(NAME);
        modelConfigMapper.insert(first);
        assertThat(first.getId()).isNotNull();

        // 改之前的行为：软删行仍被算进重名，这里会是 1
        assertThat(modelConfigMapper.countNameConflict(TEST_USER_ID, NAME, 0L))
                .as("存活时应当算一次重名")
                .isEqualTo(1L);

        modelConfigMapper.update(null, Wrappers.<ModelConfigEntity>lambdaUpdate()
                .eq(ModelConfigEntity::getId, first.getId())
                .set(ModelConfigEntity::getDeletedAt, LocalDateTime.now()));

        assertThat(modelConfigMapper.countNameConflict(TEST_USER_ID, NAME, 0L))
                .as("软删之后不该再算重名，否则 apply 层会先抛 44006")
                .isZero();

        ModelConfigEntity second = chatConfig(NAME);
        assertThatCode(() -> modelConfigMapper.insert(second))
                .as("部分唯一索引应当放行：软删行不进索引")
                .doesNotThrowAnyException();
        assertThat(second.getId())
                .as("重建的是新行，旧行仍保留软删记录（审计）")
                .isNotEqualTo(first.getId());
    }

    @Test
    @DisplayName("对照：两个存活同名仍然被拦（唯一性没有被整个放开）")
    void twoAliveSameNameStillBlocked() {
        modelConfigMapper.insert(chatConfig(NAME));

        // 服务层正是靠捕获这个异常兜住并发竞态，所以这里断言到具体子类
        assertThatThrownBy(() -> modelConfigMapper.insert(chatConfig(NAME)))
                .as("存活同名必须继续撞 uk_model_config_name_active")
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    private static ModelConfigEntity chatConfig(String name) {
        LocalDateTime now = LocalDateTime.now();
        ModelConfigEntity entity = new ModelConfigEntity();
        entity.setProviderCode("deepseek");
        entity.setName(name);
        entity.setModelName("deepseek-chat");
        entity.setModelType("chat");
        entity.setApiKeyCipher("cipher");
        entity.setApiKeyIv("iv");
        entity.setApiKeyPrefix("sk-1****");
        entity.setStatus("active");
        entity.setCreatedBy(TEST_USER_ID);
        entity.setCreatedAt(now);
        entity.setUpdatedAt(now);
        return entity;
    }
}