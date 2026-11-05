package com.minicoze.server.modelmanagement.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.modelmanagement.entity.ModelConfigEntity;
import com.minicoze.server.modelmanagement.entity.ModelProviderEntity;

/** 「模型是否可用」判定单测（docs/18 §9.1） */
class ModelUsabilityRulesTest {

    @Test
    @DisplayName("四条件全满足 → NONE")
    void shouldBeUsable() {
        assertThat(ModelUsabilityRules.check(config("active"), provider("active")))
                .isEqualTo(ModelUsabilityRules.Unavailable.NONE);
    }

    @Test
    @DisplayName("配置不存在 → CONFIG_MISSING，抛 40401")
    void shouldRejectMissingConfig() {
        assertThat(ModelUsabilityRules.check(null, provider("active")))
                .isEqualTo(ModelUsabilityRules.Unavailable.CONFIG_MISSING);
        assertThatThrownBy(() -> ModelUsabilityRules.assertUsable(null, provider("active")))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ErrorCode.MODEL_CONFIG_NOT_FOUND.getCode());
    }

    @Test
    @DisplayName("模型停用 → 44007")
    void shouldRejectDisabledConfig() {
        assertThatThrownBy(() -> ModelUsabilityRules.assertUsable(config("disabled"), provider("active")))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ErrorCode.MODEL_STATUS_ILLEGAL.getCode());
    }

    @Test
    @DisplayName("服务商停用 / 不存在 → 40400（不是 44002）")
    void shouldRejectProviderIssue() {
        assertThat(ModelUsabilityRules.check(config("active"), provider("disabled")))
                .isEqualTo(ModelUsabilityRules.Unavailable.PROVIDER_DISABLED);
        assertThat(ModelUsabilityRules.check(config("active"), null))
                .isEqualTo(ModelUsabilityRules.Unavailable.PROVIDER_MISSING);

        assertThatThrownBy(() -> ModelUsabilityRules.assertUsable(config("active"), provider("disabled")))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ErrorCode.NOT_FOUND.getCode());
        assertThatThrownBy(() -> ModelUsabilityRules.assertUsable(config("active"), null))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ErrorCode.NOT_FOUND.getCode());
    }

    @Test
    @DisplayName("reasonOf：可用时为 null，其余有文案")
    void shouldDescribeReason() {
        assertThat(ModelUsabilityRules.reasonOf(ModelUsabilityRules.Unavailable.NONE)).isNull();
        for (ModelUsabilityRules.Unavailable state : ModelUsabilityRules.Unavailable.values()) {
            if (state != ModelUsabilityRules.Unavailable.NONE) {
                assertThat(ModelUsabilityRules.reasonOf(state)).isNotBlank();
            }
        }
    }

    private static ModelConfigEntity config(String status) {
        ModelConfigEntity config = new ModelConfigEntity();
        config.setId(1L);
        config.setProviderCode("deepseek");
        config.setStatus(status);
        return config;
    }

    private static ModelProviderEntity provider(String status) {
        ModelProviderEntity provider = new ModelProviderEntity();
        provider.setCode("deepseek");
        provider.setName("DeepSeek（深度求索）");
        provider.setStatus(status);
        return provider;
    }
}
