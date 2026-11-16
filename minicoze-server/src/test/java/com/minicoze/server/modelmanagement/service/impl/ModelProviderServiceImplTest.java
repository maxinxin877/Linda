package com.minicoze.server.modelmanagement.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.modelmanagement.dto.ModelProviderCreateDTO;
import com.minicoze.server.modelmanagement.dto.ModelProviderUpdateDTO;
import com.minicoze.server.modelmanagement.entity.ModelProviderEntity;
import com.minicoze.server.modelmanagement.mapper.ModelConfigMapper;
import com.minicoze.server.modelmanagement.mapper.ModelProviderMapper;
import com.minicoze.server.modelmanagement.vo.ModelProviderVO;

/** 服务商业务：协议、编码不可改、内置只读、创建者校验、删除前置校验 */
@ExtendWith(MockitoExtension.class)
class ModelProviderServiceImplTest {

    private static final long USER_ID = 7L;
    private static final long PROVIDER_ID = 1001L;

    @Mock
    private ModelProviderMapper modelProviderMapper;

    @Mock
    private ModelConfigMapper modelConfigMapper;

    @Mock
    private BaseUrlValidator baseUrlValidator;

    private ModelProviderServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new ModelProviderServiceImpl(modelProviderMapper, modelConfigMapper, baseUrlValidator);
    }

    @Test
    @DisplayName("新建：不支持的协议（azure）→ 40000")
    void createShouldRejectOtherProtocol() {
        ModelProviderCreateDTO dto = new ModelProviderCreateDTO("minimax", "MiniMax", "azure",
                "https://api.minimax.com/v1", null, null);

        assertThatThrownBy(() -> service.create(dto, USER_ID))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ErrorCode.PARAM_INVALID.getCode());
    }

    @Test
    @DisplayName("新建：anthropic 协议可入库（二期接入 /messages）")
    void createShouldAcceptAnthropicProtocol() {
        when(modelProviderMapper.countByCodeIncludeDeleted("anthropic")).thenReturn(0L);
        when(baseUrlValidator.validate(any(), any())).thenReturn("https://api.anthropic.com/v1");
        when(modelProviderMapper.insert(any(ModelProviderEntity.class))).thenAnswer(inv -> {
            ModelProviderEntity entity = inv.getArgument(0);
            entity.setId(PROVIDER_ID);
            assertThat(entity.getProtocol()).isEqualTo("anthropic");
            return 1;
        });

        ModelProviderVO vo = service.create(new ModelProviderCreateDTO("anthropic", "Anthropic",
                "Anthropic", "https://api.anthropic.com/v1", null, null), USER_ID);

        assertThat(vo.protocol()).isEqualTo("anthropic");
    }

    @Test
    @DisplayName("新建：编码重复（含软删）→ 40000")
    void createShouldRejectDuplicateCode() {
        when(modelProviderMapper.countByCodeIncludeDeleted("minimax")).thenReturn(1L);

        ModelProviderCreateDTO dto = new ModelProviderCreateDTO("minimax", "MiniMax", null,
                "https://api.minimax.com/v1", null, null);

        assertThatThrownBy(() -> service.create(dto, USER_ID))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ErrorCode.PARAM_INVALID.getCode());
    }

    @Test
    @DisplayName("新建：编码归一为小写，is_builtin=false，状态 active")
    void createShouldNormalizeCodeAndMarkCustom() {
        when(modelProviderMapper.countByCodeIncludeDeleted("minimax")).thenReturn(0L);
        when(baseUrlValidator.validate(any(), any())).thenReturn("https://api.minimax.com/v1");
        when(modelProviderMapper.insert(any(ModelProviderEntity.class))).thenAnswer(inv -> {
            ModelProviderEntity entity = inv.getArgument(0);
            entity.setId(PROVIDER_ID);
            assertThat(entity.getCode()).isEqualTo("minimax");
            assertThat(entity.getIsBuiltin()).isFalse();
            assertThat(entity.getStatus()).isEqualTo("active");
            assertThat(entity.getCreatedBy()).isEqualTo(USER_ID);
            return 1;
        });

        ModelProviderVO vo = service.create(new ModelProviderCreateDTO("MiniMax", "MiniMax", null,
                "https://api.minimax.com/v1", null, null), USER_ID);

        assertThat(vo.code()).isEqualTo("minimax");
        assertThat(vo.isBuiltin()).isFalse();
        assertThat(vo.status()).isEqualTo("active");
    }

    @Test
    @DisplayName("更新：内置服务商只读 → 44008")
    void updateShouldRejectBuiltin() {
        when(modelProviderMapper.selectAliveById(PROVIDER_ID)).thenReturn(builtinProvider());

        assertThatThrownBy(() -> service.update(PROVIDER_ID,
                new ModelProviderUpdateDTO("改名", null, null, null, null, null, null), USER_ID))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ErrorCode.BUILTIN_PROVIDER_IMMUTABLE.getCode());
    }

    @Test
    @DisplayName("更新：非创建者 → 40300")
    void updateShouldRejectNonOwner() {
        when(modelProviderMapper.selectAliveById(PROVIDER_ID)).thenReturn(customProvider(USER_ID + 1));

        assertThatThrownBy(() -> service.update(PROVIDER_ID,
                new ModelProviderUpdateDTO("改名", null, null, null, null, null, null), USER_ID))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ErrorCode.FORBIDDEN.getCode());
    }

    @Test
    @DisplayName("更新：改 code → 40000（跨模块按 code 等值匹配）")
    void updateShouldRejectCodeChange() {
        when(modelProviderMapper.selectAliveById(PROVIDER_ID)).thenReturn(customProvider(USER_ID));

        assertThatThrownBy(() -> service.update(PROVIDER_ID,
                new ModelProviderUpdateDTO(null, null, null, null, null, "other-code", null), USER_ID))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ErrorCode.PARAM_INVALID.getCode());
    }

    @Test
    @DisplayName("更新：改 protocol → 40000")
    void updateShouldRejectProtocolChange() {
        when(modelProviderMapper.selectAliveById(PROVIDER_ID)).thenReturn(customProvider(USER_ID));

        assertThatThrownBy(() -> service.update(PROVIDER_ID,
                new ModelProviderUpdateDTO(null, null, null, null, null, null, "azure"), USER_ID))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ErrorCode.PARAM_INVALID.getCode());
    }

    @Test
    @DisplayName("更新：同值 code / protocol 回传不报错（只做变更检测）")
    void updateShouldAllowSameCodeAndProtocol() {
        when(modelProviderMapper.selectAliveById(PROVIDER_ID)).thenReturn(customProvider(USER_ID));
        when(modelProviderMapper.update(isNull(), any())).thenReturn(1);

        service.update(PROVIDER_ID,
                new ModelProviderUpdateDTO("新名字", null, null, null, null, "custom-a", "openai"), USER_ID);

        verify(modelProviderMapper).update(isNull(), any());
    }

    @Test
    @DisplayName("删除：其下仍有未删除模型 → 44009")
    void deleteShouldRejectWhenModelsExist() {
        when(modelProviderMapper.selectAliveById(PROVIDER_ID)).thenReturn(customProvider(USER_ID));
        when(modelConfigMapper.countAliveByProvider("custom-a")).thenReturn(2L);

        assertThatThrownBy(() -> service.delete(PROVIDER_ID, USER_ID))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ErrorCode.RESOURCE_IN_USE.getCode());

        verify(modelProviderMapper, never()).update(any(), any());
    }

    @Test
    @DisplayName("删除：内置服务商 → 44008")
    void deleteShouldRejectBuiltin() {
        when(modelProviderMapper.selectAliveById(PROVIDER_ID)).thenReturn(builtinProvider());

        assertThatThrownBy(() -> service.delete(PROVIDER_ID, USER_ID))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ErrorCode.BUILTIN_PROVIDER_IMMUTABLE.getCode());
    }

    @Test
    @DisplayName("删除：乐观路径 → 软删")
    void deleteShouldSoftDelete() {
        when(modelProviderMapper.selectAliveById(PROVIDER_ID)).thenReturn(customProvider(USER_ID));
        when(modelConfigMapper.countAliveByProvider("custom-a")).thenReturn(0L);

        service.delete(PROVIDER_ID, USER_ID);

        verify(modelProviderMapper).update(isNull(), any());
    }

    @Test
    @DisplayName("列表：默认只查 active")
    void listShouldFilterActiveByDefault() {
        when(modelProviderMapper.selectAliveList(eq("active"), isNull(), eq(USER_ID))).thenReturn(List.of());

        service.list(null, null, null, USER_ID);

        verify(modelProviderMapper).selectAliveList("active", null, USER_ID);
    }

    @Test
    @DisplayName("列表：includeDisabled=true 时不过滤状态")
    void listShouldIncludeDisabled() {
        when(modelProviderMapper.selectAliveList(isNull(), isNull(), eq(USER_ID))).thenReturn(List.of());

        service.list(null, true, null, USER_ID);

        verify(modelProviderMapper).selectAliveList(null, null, USER_ID);
    }

    @Test
    @DisplayName("详情：不存在 → 40400")
    void detailShouldRejectMissing() {
        when(modelProviderMapper.selectAliveById(PROVIDER_ID)).thenReturn(null);

        assertThatThrownBy(() -> service.detail(PROVIDER_ID, USER_ID))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ErrorCode.NOT_FOUND.getCode());
    }

    // ------------------------------------------------------------------
    // 夹具
    // ------------------------------------------------------------------

    private static ModelProviderEntity builtinProvider() {
        ModelProviderEntity entity = customProvider(0L);
        entity.setCode("deepseek");
        entity.setName("DeepSeek");
        entity.setIsBuiltin(true);
        return entity;
    }

    private static ModelProviderEntity customProvider(long createdBy) {
        ModelProviderEntity entity = new ModelProviderEntity();
        entity.setId(PROVIDER_ID);
        entity.setCode("custom-a");
        entity.setName("自定义");
        entity.setProtocol("openai");
        entity.setBaseUrl("https://api.example.com/v1");
        entity.setIsBuiltin(false);
        entity.setStatus("active");
        entity.setCreatedBy(createdBy);
        return entity;
    }

    // ------------------------------------------------------------------
    // 租户隔离（D）
    // ------------------------------------------------------------------

    @Test
    @DisplayName("详情：别人的自定义服务商 → 40400")
    void detailShouldHideOthersCustomProvider() {
        when(modelProviderMapper.selectAliveById(PROVIDER_ID)).thenReturn(customProvider(USER_ID + 1));

        assertThatThrownBy(() -> service.detail(PROVIDER_ID, USER_ID))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ErrorCode.NOT_FOUND.getCode());
    }

    @Test
    @DisplayName("详情：内置服务商对所有人可见")
    void detailShouldExposeBuiltin() {
        when(modelProviderMapper.selectAliveById(PROVIDER_ID)).thenReturn(builtinProvider());

        assertThat(service.detail(PROVIDER_ID, USER_ID).isBuiltin()).isTrue();
    }
}