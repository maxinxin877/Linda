package com.minicoze.server.modelmanagement.service.impl;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import org.springframework.stereotype.Service;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.modelmanagement.entity.ModelConfigEntity;
import com.minicoze.server.modelmanagement.entity.ModelProviderEntity;
import com.minicoze.server.modelmanagement.mapper.ModelConfigMapper;
import com.minicoze.server.modelmanagement.mapper.ModelProviderMapper;
import com.minicoze.server.modelmanagement.service.ModelAvailabilityService;
import com.minicoze.server.modelmanagement.vo.ModelAvailabilityVO;
import com.minicoze.server.modelmanagement.vo.ModelConfigVO;

/** 模型可用性校验实现：只读，无事务 */
@Service
public class ModelAvailabilityServiceImpl implements ModelAvailabilityService {

    /** 批量体检上限：与列表分页上限一致，避免一次 IN 参数过多 */
    private static final int MAX_BATCH = 100;

    private final ModelConfigMapper modelConfigMapper;
    private final ModelProviderMapper modelProviderMapper;

    public ModelAvailabilityServiceImpl(ModelConfigMapper modelConfigMapper,
                                        ModelProviderMapper modelProviderMapper) {
        this.modelConfigMapper = modelConfigMapper;
        this.modelProviderMapper = modelProviderMapper;
    }

    @Override
    public ModelConfigVO requireUsable(Long modelConfigId) {
        ModelConfigEntity config = modelConfigMapper.selectAliveById(modelConfigId);
        ModelProviderEntity provider = config == null
                ? null : modelProviderMapper.selectAliveByCode(config.getProviderCode());
        // 不可用时在这里抛 40401 / 44007 / 40400，调用方原样透传
        ModelUsabilityRules.assertUsable(config, provider);
        return ModelVoAssembler.config(config, provider.getName());
    }

    @Override
    public Optional<ModelConfigVO> findUsable(String providerCode, String modelName) {
        if (providerCode == null || providerCode.isBlank()
                || modelName == null || modelName.isBlank()) {
            return Optional.empty();
        }
        // 服务商 code 入库时为小写，这里同样规范化，避免历史快照里的大小写差异导致查不到
        String providerCodeKey = providerCode.trim().toLowerCase(Locale.ROOT);
        ModelProviderEntity provider = modelProviderMapper.selectAliveByCode(providerCodeKey);
        if (provider == null) {
            return Optional.empty();
        }
        // SQL 已过滤软删 + status='active'，这里再按统一规则复核服务商状态
        List<ModelConfigEntity> candidates =
                modelConfigMapper.selectUsableByProviderAndModel(providerCodeKey, modelName.trim());
        for (ModelConfigEntity config : candidates) {
            if (ModelUsabilityRules.check(config, provider) == ModelUsabilityRules.Unavailable.NONE) {
                return Optional.of(ModelVoAssembler.config(config, provider.getName()));
            }
        }
        return Optional.empty();
    }

    @Override
    public List<ModelAvailabilityVO> checkUsable(Collection<Long> modelConfigIds) {
        if (modelConfigIds == null || modelConfigIds.isEmpty()) {
            return List.of();
        }
        List<Long> ids = modelConfigIds.stream()
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (ids.isEmpty()) {
            return List.of();
        }
        if (ids.size() > MAX_BATCH) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "单次最多校验 " + MAX_BATCH + " 个模型");
        }

        Map<Long, ModelConfigEntity> configs = new LinkedHashMap<>();
        for (ModelConfigEntity config : modelConfigMapper.selectAliveByIds(ids)) {
            configs.put(config.getId(), config);
        }
        // 服务商表行数极少，一次取全；软删的服务商不在结果里 → 视为 PROVIDER_MISSING
        Map<String, ModelProviderEntity> providers = new LinkedHashMap<>();
        for (ModelProviderEntity provider : modelProviderMapper.selectAllAlive()) {
            providers.put(provider.getCode(), provider);
        }

        return ids.stream().map(id -> {
            ModelConfigEntity config = configs.get(id);
            ModelProviderEntity provider = config == null
                    ? null : providers.get(config.getProviderCode());
            ModelUsabilityRules.Unavailable state = ModelUsabilityRules.check(config, provider);
            return new ModelAvailabilityVO(
                    String.valueOf(id),
                    state == ModelUsabilityRules.Unavailable.NONE,
                    ModelUsabilityRules.reasonOf(state),
                    config == null ? null : config.getModelName(),
                    provider == null ? null : provider.getName());
        }).toList();
    }
}
