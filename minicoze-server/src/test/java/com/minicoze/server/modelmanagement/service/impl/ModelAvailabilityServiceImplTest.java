package com.minicoze.server.modelmanagement.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.modelmanagement.entity.ModelConfigEntity;
import com.minicoze.server.modelmanagement.entity.ModelProviderEntity;
import com.minicoze.server.modelmanagement.mapper.ModelConfigMapper;
import com.minicoze.server.modelmanagement.mapper.ModelProviderMapper;
import com.minicoze.server.modelmanagement.vo.ModelAvailabilityVO;
import com.minicoze.server.modelmanagement.vo.ModelConfigVO;

/** 跨模块可用性契约单测（docs/18 §9.2） */
class ModelAvailabilityServiceImplTest {

    private ModelConfigMapper configMapper;
    private ModelProviderMapper providerMapper;
    private ModelAvailabilityServiceImpl service;

    @BeforeEach
    void setUp() {
        configMapper = mock(ModelConfigMapper.class);
        providerMapper = mock(ModelProviderMapper.class);
        service = new ModelAvailabilityServiceImpl(configMapper, providerMapper);
    }

    @Test
    @DisplayName("requireUsable：四条件满足 → 返回 VO 且带 providerName")
    void shouldReturnUsableModel() {
        when(configMapper.selectAliveById(1L)).thenReturn(config(1L, "active", "deepseek"));
        when(providerMapper.selectAliveByCode("deepseek")).thenReturn(provider("deepseek", "active"));

        ModelConfigVO vo = service.requireUsable(1L);

        assertThat(vo.id()).isEqualTo("1");
        assertThat(vo.providerName()).isEqualTo("DeepSeek（深度求索）");
        assertThat(vo.apiKeyPrefix()).isEqualTo("sk-x****");
    }

    @Test
    @DisplayName("requireUsable：不存在 → 40401")
    void shouldRejectMissing() {
        when(configMapper.selectAliveById(9L)).thenReturn(null);

        assertThatThrownBy(() -> service.requireUsable(9L))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ErrorCode.MODEL_CONFIG_NOT_FOUND.getCode());
    }

    @Test
    @DisplayName("requireUsable：服务商停用 → 40400")
    void shouldRejectDisabledProvider() {
        when(configMapper.selectAliveById(1L)).thenReturn(config(1L, "active", "deepseek"));
        when(providerMapper.selectAliveByCode("deepseek")).thenReturn(provider("deepseek", "disabled"));

        assertThatThrownBy(() -> service.requireUsable(1L))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ErrorCode.NOT_FOUND.getCode());
    }

    @Test
    @DisplayName("findUsable：快照命中返回；服务商停用返回空")
    void shouldFindBySnapshot() {
        when(providerMapper.selectAliveByCode("deepseek")).thenReturn(provider("deepseek", "active"));
        when(configMapper.selectUsableByProviderAndModel("deepseek", "deepseek-chat"))
                .thenReturn(List.of(config(1L, "active", "deepseek")));

        Optional<ModelConfigVO> found = service.findUsable("deepseek", "deepseek-chat");
        assertThat(found).isPresent();

        when(providerMapper.selectAliveByCode("kimi")).thenReturn(provider("kimi", "disabled"));
        assertThat(service.findUsable("kimi", "moonshot-v1-8k")).isEmpty();
    }

    @Test
    @DisplayName("findUsable：参数空白直接返回空，不查库")
    void shouldReturnEmptyOnBlank() {
        assertThat(service.findUsable(null, "x")).isEmpty();
        assertThat(service.findUsable("deepseek", " ")).isEmpty();
    }

    @Test
    @DisplayName("checkUsable：混合 3 个 → 逐条给结论与原因")
    void shouldCheckBatch() {
        when(configMapper.selectAliveByIds(anyCollection())).thenReturn(List.of(
                config(1L, "active", "deepseek"),
                config(2L, "disabled", "deepseek")));
        when(providerMapper.selectAllAlive()).thenReturn(List.of(
                provider("deepseek", "active"), provider("qwen", "disabled")));

        List<ModelAvailabilityVO> result = service.checkUsable(List.of(1L, 2L, 3L));

        assertThat(result).hasSize(3);
        assertThat(result.get(0).available()).isTrue();
        assertThat(result.get(1).reason()).contains("已停用");
        // 3 号查不到配置 → CONFIG_MISSING
        assertThat(result.get(2).reason()).contains("不存在");
    }

    // ------------------------------------------------------------------

    private static ModelConfigEntity config(Long id, String status, String providerCode) {
        ModelConfigEntity config = new ModelConfigEntity();
        config.setId(id);
        config.setProviderCode(providerCode);
        config.setName("模型" + id);
        config.setModelName("deepseek-chat");
        config.setModelType("chat");
        config.setStatus(status);
        config.setApiKeyPrefix("sk-x****");
        return config;
    }

    private static ModelProviderEntity provider(String code, String status) {
        ModelProviderEntity provider = new ModelProviderEntity();
        provider.setCode(code);
        provider.setName("deepseek".equals(code) ? "DeepSeek（深度求索）" : "Kimi（月之暗面）");
        provider.setStatus(status);
        return provider;
    }
}
