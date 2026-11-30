package com.minicoze.server.modelmanagement.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;

import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.minicoze.server.modelmanagement.service.AgentReferencePort;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.modelmanagement.dto.ApiKeyResetDTO;
import com.minicoze.server.modelmanagement.dto.ModelConfigCreateDTO;
import com.minicoze.server.modelmanagement.dto.ModelConfigUpdateDTO;
import com.minicoze.server.modelmanagement.entity.ModelConfigEntity;
import com.minicoze.server.modelmanagement.entity.ModelProviderEntity;
import com.minicoze.server.modelmanagement.mapper.ModelConfigMapper;
import com.minicoze.server.modelmanagement.mapper.ModelProviderMapper;
import com.minicoze.server.modelmanagement.service.ApiKeyCryptoService;
import com.minicoze.server.modelmanagement.vo.ModelConfigVO;

/**
 * 模型配置业务：规则层面的回归测试（Mapper 全部打桩）。
 *
 * <p>覆盖老代码靠人工保证的部分：重名、类型/维度、不可修改字段、越权、软删、Key 不被回显。
 */
@ExtendWith(MockitoExtension.class)
class ModelConfigServiceImplTest {

    private static final long USER_ID = 1L;
    private static final long CONFIG_ID = 2001L;

    @Mock
    private ModelConfigMapper modelConfigMapper;

    @Mock
    private ModelProviderMapper modelProviderMapper;

    @Mock
    private ApiKeyCryptoService apiKeyCryptoService;

    @Mock
    private BaseUrlValidator baseUrlValidator;

    @Mock
    private AgentReferencePort agentReferencePort;

    private ModelConfigServiceImpl service;

    /**
     * 预热 MyBatis-Plus 的 lambda 元数据缓存。
     *
     * <p>delete/updateStatus 用 {@code LambdaUpdateWrapper}，它依赖实体元数据；
     * 纯单测没有 SqlSessionFactory，缓存未初始化时会在解析列名处抛
     * “can not find lambda cache”。加 rerank 用例后方法执行顺序变化暴露了这个问题，
     * 这里显式初始化一次，与 ChunkConfigPersistenceTest 的做法一致。
     */
    @BeforeAll
    static void initTableInfo() {
        if (TableInfoHelper.getTableInfo(ModelConfigEntity.class) == null) {
            MapperBuilderAssistant assistant =
                    new MapperBuilderAssistant(new MybatisConfiguration(), "");
            assistant.setCurrentNamespace(ModelConfigServiceImplTest.class.getName());
            TableInfoHelper.initTableInfo(assistant, ModelConfigEntity.class);
        }
    }

    @BeforeEach
    void setUp() {
        service = new ModelConfigServiceImpl(modelConfigMapper, modelProviderMapper,
                apiKeyCryptoService, baseUrlValidator, agentReferencePort);
    }

    // ------------------------------------------------------------------
    // create
    // ------------------------------------------------------------------

    @Test
    @DisplayName("新建：服务商不存在或停用 → 40400")
    void createShouldRejectMissingProvider() {
        when(modelProviderMapper.selectAliveByCode("deepseek")).thenReturn(null);

        assertThatThrownBy(() -> service.create(chatDto("DeepSeek", "deepseek-chat", null), USER_ID))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ErrorCode.NOT_FOUND.getCode());
    }

    @Test
    @DisplayName("新建：服务商编码大小写不敏感（DeepSeek 也能查到 deepseek）")
    void createShouldNormalizeProviderCodeCase() {
        ModelProviderEntity provider = provider("deepseek", "DeepSeek", "active");
        when(modelProviderMapper.selectAliveByCode("deepseek")).thenReturn(provider);
        when(baseUrlValidator.validate(any(), anyString())).thenReturn(null);
        when(modelConfigMapper.countNameConflict(USER_ID, "我的模型", 0L)).thenReturn(0L);
        when(apiKeyCryptoService.encrypt("sk-12345678"))
                .thenReturn(new ApiKeyCryptoService.EncryptedApiKey("c", "i", "sk-1****", "fp"));
        when(modelConfigMapper.insert(any(ModelConfigEntity.class))).thenAnswer(inv -> {
            inv.<ModelConfigEntity>getArgument(0).setId(CONFIG_ID);
            return 1;
        });

        ModelConfigVO vo = service.create(chatDto("DeepSeek", "deepseek-chat", null), USER_ID);

        assertThat(vo.providerCode()).isEqualTo("deepseek");
        assertThat(vo.providerName()).isEqualTo("DeepSeek");
    }

    @Test
    @DisplayName("新建：chat 模型不能带 embeddingDim → 40000")
    void createShouldRejectChatWithDim() {
        when(modelProviderMapper.selectAliveByCode("deepseek")).thenReturn(provider("deepseek", "DeepSeek", "active"));

        assertThatThrownBy(() -> service.create(chatDto("deepseek", "deepseek-chat", 1024), USER_ID))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ErrorCode.PARAM_INVALID.getCode());
    }

    @Test
    @DisplayName("新建：embedding 模型必须带 embeddingDim → 40000")
    void createShouldRejectEmbeddingWithoutDim() {
        when(modelProviderMapper.selectAliveByCode("qwen")).thenReturn(provider("qwen", "通义千问", "active"));

        ModelConfigCreateDTO dto = new ModelConfigCreateDTO("qwen", "向量模型", "text-embedding-v4",
                "embedding", null, null,null, "sk-12345678",null);

        assertThatThrownBy(() -> service.create(dto, USER_ID))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ErrorCode.PARAM_INVALID.getCode());
    }

    @Test
    @DisplayName("新建：vision / video 是不带维度的独立类型（不再挂在 chat 名下）")
    void createShouldAcceptVisionAndVideoWithoutDim() {
        when(modelProviderMapper.selectAliveByCode("volcengine"))
                .thenReturn(provider("volcengine", "火山引擎（方舟）", "active"));
        when(baseUrlValidator.validate(any(), anyString())).thenReturn(null);
        when(modelConfigMapper.countNameConflict(anyLong(), anyString(), eq(0L))).thenReturn(0L);
        when(apiKeyCryptoService.encrypt("sk-12345678"))
                .thenReturn(new ApiKeyCryptoService.EncryptedApiKey("c", "i", "sk-1****", "fp"));
        when(modelConfigMapper.insert(any(ModelConfigEntity.class))).thenAnswer(inv -> {
            ModelConfigEntity entity = inv.getArgument(0);
            entity.setId(CONFIG_ID);
            // DB 的 ck_model_config_embedding_dim 要求 chat/vision/video 的维度必须为 NULL
            assertThat(entity.getEmbeddingDim()).isNull();
            assertThat(entity.getEmbeddingDims()).isNull();
            return 1;
        });

        ModelConfigVO vision = service.create(new ModelConfigCreateDTO("volcengine", "视觉模型",
                "doubao-seed-1-6-250615", "vision", null, null, null, "sk-12345678", null), USER_ID);
        ModelConfigVO video = service.create(new ModelConfigCreateDTO("volcengine", "视频模型",
                "doubao-seedance-1-0-pro-250528", "video", null, null, null, "sk-12345678", null), USER_ID);

        assertThat(vision.modelType()).isEqualTo("vision");
        assertThat(vision.embeddingDim()).isNull();
        assertThat(video.modelType()).isEqualTo("video");
        assertThat(video.embeddingDim()).isNull();
    }

    @Test
    @DisplayName("新建：rerank 模型维度必须为空（与 vision/video 同组）")
    void createRerankModelWithoutDim() {
        when(modelProviderMapper.selectAliveByCode("siliconflow"))
                .thenReturn(provider("siliconflow", "硅基流动", "active"));
        when(modelConfigMapper.countNameConflict(anyLong(), eq("重排模型"), eq(0L))).thenReturn(0L);
        when(apiKeyCryptoService.encrypt(anyString()))
                .thenReturn(new ApiKeyCryptoService.EncryptedApiKey("cipher", "iv", "sk-", "fp"));
        when(modelConfigMapper.insert(any(ModelConfigEntity.class))).thenAnswer(inv -> {
            ModelConfigEntity entity = inv.getArgument(0);
            entity.setId(CONFIG_ID);
            return 1;
        });

        ModelConfigVO rerank = service.create(new ModelConfigCreateDTO("siliconflow", "重排模型",
                "BAAI/bge-reranker-v2-m3", "rerank", null, null, null, "sk-12345678", null), USER_ID);

        assertThat(rerank.modelType()).isEqualTo("rerank");
        assertThat(rerank.embeddingDim()).isNull();
    }

    @Test
    @DisplayName("新建：rerank 带 embeddingDim → 40000（维度是 embedding 的专属契约）")
    void createShouldRejectRerankWithDim() {
        when(modelProviderMapper.selectAliveByCode("siliconflow"))
                .thenReturn(provider("siliconflow", "硅基流动", "active"));

        assertThatThrownBy(() -> service.create(new ModelConfigCreateDTO("siliconflow", "重排模型",
                "BAAI/bge-reranker-v2-m3", "rerank", 1024, null, null, "sk-12345678", null), USER_ID))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ErrorCode.PARAM_INVALID.getCode());
    }

    @Test
    @DisplayName("新建：anthropic 服务商下不能建 rerank（该协议没有重排接口）→ 40000")
    void createShouldRejectRerankUnderAnthropicProvider() {
        ModelProviderEntity anthropic = provider("anthropic", "Anthropic", "active");
        anthropic.setProtocol("anthropic");
        when(modelProviderMapper.selectAliveByCode("anthropic")).thenReturn(anthropic);

        assertThatThrownBy(() -> service.create(new ModelConfigCreateDTO("anthropic", "重排模型",
                "rerank-english-v3.0", "rerank", null, null, null, "sk-12345678", null), USER_ID))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ErrorCode.PARAM_INVALID.getCode());
    }

    @Test
    @DisplayName("新建：vision 带 embeddingDim → 40000（维度是 embedding 的专属契约）")
    void createShouldRejectVisionWithDim() {
        when(modelProviderMapper.selectAliveByCode("volcengine"))
                .thenReturn(provider("volcengine", "火山引擎（方舟）", "active"));

        assertThatThrownBy(() -> service.create(new ModelConfigCreateDTO("volcengine", "视觉模型",
                "doubao-seed-1-6-250615", "vision", 1024, null, null, "sk-12345678", null), USER_ID))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ErrorCode.PARAM_INVALID.getCode());
    }

    @Test
    @DisplayName("新建：anthropic 服务商下不能建 embedding（该协议没有向量接口）→ 40000")
    void createShouldRejectEmbeddingUnderAnthropicProvider() {
        ModelProviderEntity anthropic = provider("anthropic", "Anthropic", "active");
        anthropic.setProtocol("anthropic");
        when(modelProviderMapper.selectAliveByCode("anthropic")).thenReturn(anthropic);

        ModelConfigCreateDTO dto = new ModelConfigCreateDTO("anthropic", "向量模型", "voyage-3",
                "embedding", 1024, null, null, "sk-12345678", null);

        assertThatThrownBy(() -> service.create(dto, USER_ID))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ErrorCode.PARAM_INVALID.getCode());
    }

    @Test
    @DisplayName("新建：重名 → 44006")
    void createShouldRejectDuplicateName() {
        when(modelProviderMapper.selectAliveByCode("deepseek")).thenReturn(provider("deepseek", "DeepSeek", "active"));
        when(baseUrlValidator.validate(any(), anyString())).thenReturn(null);
        when(modelConfigMapper.countNameConflict(USER_ID, "我的模型", 0L)).thenReturn(1L);

        assertThatThrownBy(() -> service.create(chatDto("deepseek", "deepseek-chat", null), USER_ID))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ErrorCode.MODEL_NAME_EXISTS.getCode());
    }

    @Test
    @DisplayName("新建：Key 加密入库，出参只有前缀")
    void createShouldEncryptKeyAndExposeOnlyPrefix() {
        when(modelProviderMapper.selectAliveByCode("deepseek")).thenReturn(provider("deepseek", "DeepSeek", "active"));
        when(baseUrlValidator.validate(any(), anyString())).thenReturn(null);
        when(modelConfigMapper.countNameConflict(USER_ID, "我的模型", 0L)).thenReturn(0L);
        when(apiKeyCryptoService.encrypt("sk-12345678"))
                .thenReturn(new ApiKeyCryptoService.EncryptedApiKey("cipher", "iv", "sk-1****", "fp"));
        when(modelConfigMapper.insert(any(ModelConfigEntity.class))).thenAnswer(inv -> {
            ModelConfigEntity entity = inv.getArgument(0);
            entity.setId(CONFIG_ID);
            assertThat(entity.getApiKeyCipher()).isEqualTo("cipher");
            assertThat(entity.getApiKeyIv()).isEqualTo("iv");
            assertThat(entity.getApiKeyFingerprint()).isEqualTo("fp");
            assertThat(entity.getStatus()).isEqualTo("active");
            return 1;
        });

        ModelConfigVO vo = service.create(chatDto("deepseek", "deepseek-chat", null), USER_ID);

        assertThat(vo.apiKeyPrefix()).isEqualTo("sk-1****");
        assertThat(vo.modelType()).isEqualTo("chat");
        assertThat(vo.embeddingDim()).isNull();
    }

    // ------------------------------------------------------------------
    // update
    // ------------------------------------------------------------------

    @Test
    @DisplayName("更新：改 modelType → 40000（只能删除后重建）")
    void updateShouldRejectTypeChange() {
        when(modelConfigMapper.selectAliveById(CONFIG_ID)).thenReturn(chatEntity());

        assertThatThrownBy(() -> service.update(CONFIG_ID,
                new ModelConfigUpdateDTO(null, null, null, null, null, null, "embedding", null, null), USER_ID))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ErrorCode.PARAM_INVALID.getCode());
    }

    @Test
    @DisplayName("更新：改 embeddingDim → 40000")
    void updateShouldRejectDimChange() {
        when(modelConfigMapper.selectAliveById(CONFIG_ID)).thenReturn(chatEntity());

        assertThatThrownBy(() -> service.update(CONFIG_ID,
                new ModelConfigUpdateDTO(null, null, null, null, null, null, null, 1024, null), USER_ID))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ErrorCode.PARAM_INVALID.getCode());
    }

    @Test
    @DisplayName("更新：改 providerCode → 40000（不支持跨服务商迁移）")
    void updateShouldRejectProviderChange() {
        when(modelConfigMapper.selectAliveById(CONFIG_ID)).thenReturn(chatEntity());

        assertThatThrownBy(() -> service.update(CONFIG_ID,
                new ModelConfigUpdateDTO(null, null, null, null, null, "qwen", null, null, null), USER_ID))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ErrorCode.PARAM_INVALID.getCode());
    }

    @Test
    @DisplayName("更新：apiKey 传空串 → 保持原 Key，不调用加密")
    void updateShouldKeepKeyWhenApiKeyBlank() {
        when(modelConfigMapper.selectAliveById(CONFIG_ID)).thenReturn(chatEntity());
        when(modelProviderMapper.selectAliveByCode("deepseek")).thenReturn(provider("deepseek", "DeepSeek", "active"));

        service.update(CONFIG_ID,
                new ModelConfigUpdateDTO(null, "deepseek-chat-new", null, "", "备注", null, null, null, null), USER_ID);

        verify(apiKeyCryptoService, never()).encrypt(any());
        verify(modelConfigMapper).update(isNull(), any());
    }

    // ------------------------------------------------------------------
    // delete / detail
    // ------------------------------------------------------------------

    @Test
    @DisplayName("删除：被 Agent 引用 → 44009")
    void deleteShouldRejectWhenReferenced() {
        when(modelConfigMapper.selectAliveById(CONFIG_ID)).thenReturn(chatEntity());
        when(agentReferencePort.existsModelConfigReference(CONFIG_ID)).thenReturn(true);

        assertThatThrownBy(() -> service.delete(CONFIG_ID, USER_ID))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ErrorCode.RESOURCE_IN_USE.getCode());

        verify(modelConfigMapper, never()).update(any(), any());
    }

    @Test
    @DisplayName("删除：非创建者 → 40300")
    void deleteShouldRejectNonOwner() {
        when(modelConfigMapper.selectAliveById(CONFIG_ID)).thenReturn(chatEntity());

        assertThatThrownBy(() -> service.delete(CONFIG_ID, 999L))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ErrorCode.FORBIDDEN.getCode());
    }

    @Test
    @DisplayName("删除：乐观路径 → 走软删 update，不再查引用以外的东西")
    void deleteShouldSoftDelete() {
        when(modelConfigMapper.selectAliveById(CONFIG_ID)).thenReturn(chatEntity());
        when(agentReferencePort.existsModelConfigReference(CONFIG_ID)).thenReturn(false);

        service.delete(CONFIG_ID, USER_ID);

        verify(modelConfigMapper).update(isNull(), any());
    }

    @Test
    @DisplayName("详情：不存在 / 已软删 → 40401")
    void detailShouldRejectMissing() {
        when(modelConfigMapper.selectAliveById(anyLong())).thenReturn(null);

        assertThatThrownBy(() -> service.detail(CONFIG_ID, USER_ID))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ErrorCode.MODEL_CONFIG_NOT_FOUND.getCode());
    }

    @Test
    @DisplayName("重置 Key：覆盖密文四列并返回新前缀")
    void resetApiKeyShouldRotateCipher() {
        when(modelConfigMapper.selectAliveById(CONFIG_ID)).thenReturn(chatEntity());
        when(apiKeyCryptoService.encrypt("sk-new-key-123"))
                .thenReturn(new ApiKeyCryptoService.EncryptedApiKey("c2", "i2", "sk-n****", "fp2"));

        var vo = service.resetApiKey(CONFIG_ID, new ApiKeyResetDTO("sk-new-key-123"), USER_ID);

        assertThat(vo.apiKeyPrefix()).isEqualTo("sk-n****");
    }

    // ------------------------------------------------------------------
    // 夹具
    // ------------------------------------------------------------------

    private static ModelConfigCreateDTO chatDto(String providerCode, String modelName, Integer dim) {
        return new ModelConfigCreateDTO(providerCode, "我的模型", modelName, "chat", dim, null,null, "sk-12345678",null);
    }

    private static ModelProviderEntity provider(String code, String name, String status) {
        ModelProviderEntity entity = new ModelProviderEntity();
        entity.setId(100L);
        entity.setCode(code);
        entity.setName(name);
        entity.setProtocol("openai");
        entity.setBaseUrl("https://api.example.com/v1");
        entity.setIsBuiltin(true);
        entity.setStatus(status);
        entity.setCreatedBy(0L);
        return entity;
    }

    private static ModelConfigEntity chatEntity() {
        ModelConfigEntity entity = new ModelConfigEntity();
        entity.setId(CONFIG_ID);
        entity.setProviderCode("deepseek");
        entity.setName("我的模型");
        entity.setModelName("deepseek-chat");
        entity.setModelType("chat");
        entity.setStatus("active");
        entity.setApiKeyCipher("c");
        entity.setApiKeyIv("i");
        entity.setApiKeyPrefix("sk-1****");
        entity.setCreatedBy(USER_ID);
        entity.setCreatedAt(LocalDateTime.now());
        entity.setUpdatedAt(LocalDateTime.now());
        return entity;
    }

    // ------------------------------------------------------------------
    // 租户隔离（D）
    // ------------------------------------------------------------------

    @Test
    @DisplayName("列表：把 viewerId 透传给 SQL（只看本人 + 系统内置）")
    void listShouldPassViewerId() {
        when(modelConfigMapper.countPage(any(), any(), any(), anyBoolean(),
                any(), eq(USER_ID))).thenReturn(0L);

        service.list(null, null, null, false, null, 1, 20, USER_ID);

        verify(modelConfigMapper).countPage(isNull(), isNull(), isNull(), eq(false), isNull(), eq(USER_ID));
    }

    @Test
    @DisplayName("详情：别人的模型 → 40401（不暴露存在性）")
    void detailShouldHideOthersModel() {
        ModelConfigEntity other = chatEntity();
        other.setCreatedBy(USER_ID + 1);
        when(modelConfigMapper.selectAliveById(CONFIG_ID)).thenReturn(other);

        assertThatThrownBy(() -> service.detail(CONFIG_ID, USER_ID))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ErrorCode.MODEL_CONFIG_NOT_FOUND.getCode());
    }

    @Test
    @DisplayName("详情：系统内置模型（created_by=0）对所有人可见")
    void detailShouldExposeSystemModel() {
        ModelConfigEntity system = chatEntity();
        system.setCreatedBy(0L);
        when(modelConfigMapper.selectAliveById(CONFIG_ID)).thenReturn(system);
        when(modelProviderMapper.selectAliveByCode("deepseek")).thenReturn(provider("deepseek", "DeepSeek", "active"));

        ModelConfigVO vo = service.detail(CONFIG_ID, USER_ID);

        assertThat(vo.id()).isEqualTo(String.valueOf(CONFIG_ID));
    }

    @Test
    @DisplayName("详情：created_by 为 NULL（设计稿允许可空）视为系统行，对所有人可见")
    void detailShouldTreatNullOwnerAsSystem() {
        ModelConfigEntity system = chatEntity();
        system.setCreatedBy(null);
        when(modelConfigMapper.selectAliveById(CONFIG_ID)).thenReturn(system);
        when(modelProviderMapper.selectAliveByCode("deepseek")).thenReturn(provider("deepseek", "DeepSeek", "active"));

        assertThat(service.detail(CONFIG_ID, USER_ID).id()).isEqualTo(String.valueOf(CONFIG_ID));
    }
}