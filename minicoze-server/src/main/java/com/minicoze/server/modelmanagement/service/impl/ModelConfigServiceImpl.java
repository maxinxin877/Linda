package com.minicoze.server.modelmanagement.service.impl;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.knowledge.service.impl.EmbeddingDims;
import com.minicoze.server.modelmanagement.dto.ApiKeyResetDTO;
import com.minicoze.server.modelmanagement.dto.ModelConfigCreateDTO;
import com.minicoze.server.modelmanagement.dto.ModelConfigUpdateDTO;
import com.minicoze.server.modelmanagement.dto.ModelStatusUpdateDTO;
import com.minicoze.server.modelmanagement.entity.ModelConfigEntity;
import com.minicoze.server.modelmanagement.entity.ModelProviderEntity;
import com.minicoze.server.modelmanagement.mapper.ModelConfigMapper;
import com.minicoze.server.modelmanagement.mapper.ModelProviderMapper;
import com.minicoze.server.modelmanagement.service.AgentReferencePort;
import com.minicoze.server.modelmanagement.service.ApiKeyCryptoService;
import com.minicoze.server.modelmanagement.service.ModelConfigService;
import com.minicoze.server.modelmanagement.vo.ApiKeyResetVO;
import com.minicoze.server.modelmanagement.vo.ModelConfigPageVO;
import com.minicoze.server.modelmanagement.vo.ModelConfigVO;
import com.minicoze.server.modelmanagement.vo.ModelStatusVO;

/** 模型配置业务实现 */
@Service
public class ModelConfigServiceImpl implements ModelConfigService {

    private static final String TYPE_CHAT = "chat";
    private static final String TYPE_EMBEDDING = "embedding";
    private static final String TYPE_RERANK = "rerank";
    private static final String STATUS_ACTIVE = "active";
    private static final int DEFAULT_PAGE_SIZE = 20;
    private static final int MAX_PAGE_SIZE = 100;

    private final ModelConfigMapper modelConfigMapper;
    private final ModelProviderMapper modelProviderMapper;
    private final ApiKeyCryptoService apiKeyCryptoService;
    private final BaseUrlValidator baseUrlValidator;
    /** 核心 A 的引用反查：删除前确认没有 Agent 版本还在用它。
     *  走本模块声明的端口而非直接依赖 AgentService：核心 A 的 Service 接口属于别人的模块，
     *  这里只认端口，由 {@code AgentReferencePortAdapter} 转接。 */
    private final AgentReferencePort agentReferencePort;

    public ModelConfigServiceImpl(ModelConfigMapper modelConfigMapper,
                                  ModelProviderMapper modelProviderMapper,
                                  ApiKeyCryptoService apiKeyCryptoService,
                                  BaseUrlValidator baseUrlValidator,
                                  AgentReferencePort agentReferencePort) {
        this.modelConfigMapper = modelConfigMapper;
        this.modelProviderMapper = modelProviderMapper;
        this.apiKeyCryptoService = apiKeyCryptoService;
        this.baseUrlValidator = baseUrlValidator;
        this.agentReferencePort = agentReferencePort;
    }

    @Override
    @Transactional
    public ModelConfigVO create(ModelConfigCreateDTO dto, Long userId) {
        ModelProviderEntity provider = requireEnabledProvider(dto.providerCode());
        String modelType = dto.modelType() == null || dto.modelType().isBlank()
                ? TYPE_CHAT : dto.modelType().trim();
        validateTypeAndDim(modelType, dto.embeddingDim());
        // Anthropic 协议没有向量化接口：允许建出来只会得到一个必然失败的配置，
        // 在创建时就拦掉，比等到建知识库那一步报 502 更好排查
        if (TYPE_EMBEDDING.equals(modelType) && "anthropic".equalsIgnoreCase(provider.getProtocol())) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "Anthropic 协议不提供向量化接口，Embedding 模型请选择 OpenAI 兼容服务商");
        }
        // Anthropic 协议也没有 /rerank 端点：重排模型同样只能走 OpenAI 兼容服务商
        if (TYPE_RERANK.equals(modelType) && "anthropic".equalsIgnoreCase(provider.getProtocol())) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "Anthropic 协议不提供重排接口，Rerank 模型请选择 OpenAI 兼容服务商");
        }
        String baseUrl = baseUrlValidator.validate(dto.baseUrl(), "baseUrl");

        String name = dto.name().trim();
        if (modelConfigMapper.countNameConflict(userId, name, 0L) > 0) {
            throw new BusinessException(ErrorCode.MODEL_NAME_EXISTS, "模型名称已存在：" + name);
        }

        // 加密失败会抛 50001，此时事务随异常回滚，不会落下半条记录
        ApiKeyCryptoService.EncryptedApiKey encrypted = apiKeyCryptoService.encrypt(dto.apiKey());

        LocalDateTime now = LocalDateTime.now();
        ModelConfigEntity entity = new ModelConfigEntity();
        entity.setProviderCode(provider.getCode());
        entity.setName(name);
        entity.setModelName(dto.modelName().trim());
        entity.setModelType(modelType);
        entity.setEmbeddingDim(TYPE_EMBEDDING.equals(modelType) ? dto.embeddingDim() : null);
        entity.setEmbeddingDims(TYPE_EMBEDDING.equals(modelType)
                ? normalizeDims(dto.embeddingDims(), dto.embeddingDim())
                : null);
        entity.setBaseUrl(baseUrl);
        entity.setApiKeyCipher(encrypted.cipher());
        entity.setApiKeyIv(encrypted.iv());
        entity.setApiKeyPrefix(encrypted.prefix());
        entity.setApiKeyFingerprint(encrypted.fingerprint());
        entity.setApiKeyUpdatedAt(now);
        entity.setStatus(STATUS_ACTIVE);
        entity.setRemark(trimToNull(dto.remark()));
        entity.setCreatedBy(userId);
        entity.setCreatedAt(now);
        entity.setUpdatedAt(now);

        try {
            modelConfigMapper.insert(entity);
        } catch (DuplicateKeyException ex) {
            // uk_model_config_name_active（部分唯一索引，只约束未软删的行）兜底：
            // 上面的查重与插入之间有竞态，两个请求可能同时通过查重，插入时仍会撞索引
            throw new BusinessException(ErrorCode.MODEL_NAME_EXISTS, "模型名称已存在：" + name);
        }
        return ModelVoAssembler.config(entity, provider.getName());
    }

    @Override
    public ModelConfigPageVO list(String keyword, String providerCode, String status,
                                  boolean onlyAvailable, String modelType,
                                  Integer page, Integer pageSize, Long viewerId) {
        int currentPage = (page == null || page < 1) ? 1 : page;
        int size = (pageSize == null || pageSize < 1) ? DEFAULT_PAGE_SIZE : Math.min(pageSize, MAX_PAGE_SIZE);
        long offset = (long) (currentPage - 1) * size;

        long total = modelConfigMapper.countPage(
                trimToNull(keyword), lowerOrNull(providerCode), trimToNull(status), onlyAvailable,
                trimToNull(modelType), viewerId);
        if (total == 0 || offset >= total) {
            return new ModelConfigPageVO(total, currentPage, size, List.of());
        }

        Map<String, String> providerNames = providerNameMap();
        List<ModelConfigVO> list = modelConfigMapper.selectPage(
                        trimToNull(keyword), lowerOrNull(providerCode), trimToNull(status),
                        onlyAvailable, trimToNull(modelType), viewerId, size, offset)
                .stream()
                .map(entity -> ModelVoAssembler.config(entity, providerNames.get(entity.getProviderCode())))
                .toList();
        return new ModelConfigPageVO(total, currentPage, size, list);
    }

    @Override
    public ModelConfigVO detail(Long id, Long viewerId) {
        ModelConfigEntity entity = requireAlive(id);
        // 不是本人的、也不是系统内置（created_by = 0）→ 一律按"不存在"处理，不暴露存在性
        if (viewerId != null && !isVisibleTo(entity, viewerId)) {
            throw new BusinessException(ErrorCode.MODEL_CONFIG_NOT_FOUND);
        }
        return ModelVoAssembler.config(entity, providerNameOf(entity.getProviderCode()));
    }

    @Override
    @Transactional
    public ModelConfigVO update(Long id, ModelConfigUpdateDTO dto, Long userId) {
        ModelConfigEntity current = requireAlive(id);
        assertWritable(current, userId);

        if (dto.providerCode() != null && !dto.providerCode().isBlank()
                && !dto.providerCode().trim().equals(current.getProviderCode())) {
            // 接口文档 rk9ZKw：模型不支持跨服务商迁移
            throw new BusinessException(ErrorCode.PARAM_INVALID, "不支持修改 providerCode");
        }
        // D13：类型 / 维度不可改，只做变更检测 —— 前端把原值回传不报错，传不同值必须拦住
        if (dto.modelType() != null && !dto.modelType().isBlank()
                && !dto.modelType().trim().equals(current.getModelType())) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "模型类型不支持修改，请删除后重建");
        }
        if (dto.embeddingDim() != null && !dto.embeddingDim().equals(current.getEmbeddingDim())) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "向量维度不支持修改（已与核心 B 的索引维度绑定），请删除后重建");
        }

        LambdaUpdateWrapper<ModelConfigEntity> update = Wrappers.<ModelConfigEntity>lambdaUpdate()
                .eq(ModelConfigEntity::getId, id)
                .isNull(ModelConfigEntity::getDeletedAt)
                .set(ModelConfigEntity::getUpdatedAt, LocalDateTime.now());

        if (dto.name() != null && !dto.name().isBlank()) {
            String name = dto.name().trim();
            if (modelConfigMapper.countNameConflict(current.getCreatedBy(), name, id) > 0) {
                throw new BusinessException(ErrorCode.MODEL_NAME_EXISTS, "模型名称已存在：" + name);
            }
            update.set(ModelConfigEntity::getName, name);
        }
        if (dto.modelName() != null && !dto.modelName().isBlank()) {
            update.set(ModelConfigEntity::getModelName, dto.modelName().trim());
        }
        if (dto.baseUrl() != null) {
            // 传空串 → 置 NULL，回到"继承服务商默认地址"
            update.set(ModelConfigEntity::getBaseUrl, baseUrlValidator.validate(dto.baseUrl(), "baseUrl"));
        }
        if (dto.remark() != null) {
            update.set(ModelConfigEntity::getRemark, trimToNull(dto.remark()));
        }
        if (dto.embeddingDims() != null) {
            // 可改：只影响未来新建库的可选范围，已建库的维度已冻结、不受影响
            update.set(ModelConfigEntity::getEmbeddingDims,
                    normalizeDims(dto.embeddingDims(), current.getEmbeddingDim()));
        }
        if (dto.apiKey() != null && !dto.apiKey().isBlank()) {
            // 传了新 Key：重新加密并覆盖四列；不传 / 空串 → 保持原 Key（不清空）
            ApiKeyCryptoService.EncryptedApiKey encrypted = apiKeyCryptoService.encrypt(dto.apiKey());
            update.set(ModelConfigEntity::getApiKeyCipher, encrypted.cipher())
                    .set(ModelConfigEntity::getApiKeyIv, encrypted.iv())
                    .set(ModelConfigEntity::getApiKeyPrefix, encrypted.prefix())
                    .set(ModelConfigEntity::getApiKeyFingerprint, encrypted.fingerprint())
                    .set(ModelConfigEntity::getApiKeyUpdatedAt, LocalDateTime.now());
        }

        modelConfigMapper.update(null, update);
        return ModelVoAssembler.config(requireAlive(id), providerNameOf(current.getProviderCode()));
    }

    @Override
    @Transactional
    public void delete(Long id, Long userId) {
        ModelConfigEntity current = requireAlive(id);
        assertWritable(current, userId);
        // 被 Agent 引用则拒绝删除（44009）。
        // 核心 A 已合入（g-jiayuan 分支），适配器常驻容器，此处无需再判空。
        if (agentReferencePort.existsModelConfigReference(current.getId())) {
            throw new BusinessException(ErrorCode.RESOURCE_IN_USE, "模型已被 Agent 引用，禁止删除");
        }
        LocalDateTime now = LocalDateTime.now();
        modelConfigMapper.update(null, Wrappers.<ModelConfigEntity>lambdaUpdate()
                .eq(ModelConfigEntity::getId, id)
                .isNull(ModelConfigEntity::getDeletedAt)
                .set(ModelConfigEntity::getDeletedAt, now)
                .set(ModelConfigEntity::getUpdatedAt, now));
        // V2.9.3 起改按部分唯一索引 uk_model_config_name_active 约束：软删行不再占名，
        // 同名可以重建（旧约束 uk_model_config_name 已 drop，排查时别再按旧名去找）
    }

    @Override
    @Transactional
    public ModelStatusVO updateStatus(Long id, ModelStatusUpdateDTO dto, Long userId) {
        ModelConfigEntity current = requireAlive(id);
        assertWritable(current, userId);
        String status = dto.status().trim();
        LocalDateTime now = LocalDateTime.now();
        modelConfigMapper.update(null, Wrappers.<ModelConfigEntity>lambdaUpdate()
                .eq(ModelConfigEntity::getId, id)
                .isNull(ModelConfigEntity::getDeletedAt)
                .set(ModelConfigEntity::getStatus, status)
                .set(ModelConfigEntity::getUpdatedAt, now));
        return new ModelStatusVO(String.valueOf(id), status, ModelVoAssembler.ts(now));
    }

    @Override
    @Transactional
    public ApiKeyResetVO resetApiKey(Long id, ApiKeyResetDTO dto, Long userId) {
        ModelConfigEntity current = requireAlive(id);
        assertWritable(current, userId);
        ApiKeyCryptoService.EncryptedApiKey encrypted = apiKeyCryptoService.encrypt(dto.apiKey());
        LocalDateTime now = LocalDateTime.now();
        modelConfigMapper.update(null, Wrappers.<ModelConfigEntity>lambdaUpdate()
                .eq(ModelConfigEntity::getId, id)
                .isNull(ModelConfigEntity::getDeletedAt)
                .set(ModelConfigEntity::getApiKeyCipher, encrypted.cipher())
                .set(ModelConfigEntity::getApiKeyIv, encrypted.iv())
                .set(ModelConfigEntity::getApiKeyPrefix, encrypted.prefix())
                .set(ModelConfigEntity::getApiKeyFingerprint, encrypted.fingerprint())
                .set(ModelConfigEntity::getApiKeyUpdatedAt, now)
                .set(ModelConfigEntity::getUpdatedAt, now));
        return new ApiKeyResetVO(String.valueOf(id), encrypted.prefix(),
                ModelVoAssembler.ts(now), ModelVoAssembler.ts(now));
    }

    // ------------------------------------------------------------------
    // 内部方法
    // ------------------------------------------------------------------

    private ModelConfigEntity requireAlive(Long id) {
        ModelConfigEntity entity = modelConfigMapper.selectAliveById(id);
        if (entity == null) {
            throw new BusinessException(ErrorCode.MODEL_CONFIG_NOT_FOUND);
        }
        return entity;
    }

    private ModelProviderEntity requireEnabledProvider(String providerCode) {
        // 服务商 code 入库时统一转小写（ModelProviderServiceImpl#create），这里必须同样规范化，
        // 否则 "DeepSeek" 这类写法会查不到，误报 40400「服务商不存在」
        String code = lowerOrNull(providerCode);
        ModelProviderEntity provider = code == null ? null : modelProviderMapper.selectAliveByCode(code);
        if (provider == null || !STATUS_ACTIVE.equals(provider.getStatus())) {
            // 接口文档 1HEr3w：须命中 code 且 status=active，否则 40403（本模块落 40400，见 docs/13 D2）
            throw new BusinessException(ErrorCode.NOT_FOUND, "服务商不存在或已停用");
        }
        return provider;
    }

    /**
     * 归一化「支持的维度档位」CSV。
     *
     * <p>校验：每个档位必须是合法维度（1..2000，与 EmbeddingDims 上界一致）且为正数。
     * 不合法的档位直接报错 —— 脏档位会让建库页出现「选了才发现不行」。
     *
     * <p>返回值：null 或空串表示「只支持默认维度」。
     */
    private static String normalizeDims(String csv, Integer defaultDim) {
        if (csv == null || csv.isBlank()) {
            return null;
        }
        java.util.TreeSet<Integer> dims = new java.util.TreeSet<>();
        if (defaultDim != null && defaultDim > 0) {
            dims.add(defaultDim);
        }
        for (String part : csv.split(",")) {
            String token = part.trim();
            if (token.isEmpty()) {
                continue;
            }
            int value;
            try {
                value = Integer.parseInt(token);
            } catch (NumberFormatException e) {
                throw new BusinessException(ErrorCode.PARAM_INVALID,
                        "embeddingDims 含有非法档位：" + token + "（应为正整数）");
            }
            if (value <= 0 || value > 2000) {
                throw new BusinessException(ErrorCode.PARAM_INVALID,
                        "embeddingDims 档位必须在 1..2000 之间，当前值 " + value);
            }
            if (!EmbeddingDims.hasAnnIndex(value)) {
                // 只有建了 HNSW 索引的维度才能开放给用户选，否则检索退化为顺序扫描
                throw new BusinessException(ErrorCode.PARAM_INVALID,
                        "向量维度 " + value + " 尚未建立检索索引，无法作为可选档位；"
                                + "当前可用维度：" + EmbeddingDims.INDEXED_DIMS);
            }
            dims.add(value);
        }
        if (dims.isEmpty()) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        for (Integer d : dims) {
            if (sb.length() > 0) {
                sb.append(',');
            }
            sb.append(d);
        }
        return sb.toString();
    }

    private void validateTypeAndDim(String modelType, Integer embeddingDim) {
        if (TYPE_EMBEDDING.equals(modelType)) {
            if (embeddingDim == null || embeddingDim <= 0) {
                throw new BusinessException(ErrorCode.PARAM_INVALID,
                        "embedding 模型必须指定 embeddingDim 且大于 0");
            }
        } else if (embeddingDim != null) {
            // chat / vision / video / rerank 都不允许带向量维度：维度是 embedding 的专属契约（核心 B 索引要用）
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    modelType + " 模型不能指定 embeddingDim");
        }
    }

    private void assertWritable(ModelConfigEntity entity, Long userId) {
        if (entity.getCreatedBy() != null && !entity.getCreatedBy().equals(userId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权操作他人创建的模型配置");
        }
    }

    private Map<String, String> providerNameMap() {
        return modelProviderMapper.selectAllAlive().stream()
                .collect(Collectors.toMap(ModelProviderEntity::getCode,
                        ModelProviderEntity::getName, (a, b) -> a));
    }

    private String providerNameOf(String providerCode) {
        ModelProviderEntity provider = modelProviderMapper.selectAliveByCode(providerCode);
        return provider == null ? null : provider.getName();
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /** 可见性：本人创建的，或系统内置（created_by = 0） */
    private static boolean isVisibleTo(ModelConfigEntity entity, Long viewerId) {
        Long owner = entity.getCreatedBy();
        return owner == null || owner == 0L || owner.equals(viewerId);
    }

    /** 服务商 code 一律小写比对（入库时已小写），避免大小写造成"查不到" */
    private static String lowerOrNull(String value) {
        String trimmed = trimToNull(value);
        return trimmed == null ? null : trimmed.toLowerCase(Locale.ROOT);
    }
}
