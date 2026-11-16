package com.minicoze.server.modelmanagement.service.impl;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.modelmanagement.dto.ModelProviderCreateDTO;
import com.minicoze.server.modelmanagement.dto.ModelProviderUpdateDTO;
import com.minicoze.server.modelmanagement.entity.ModelProviderEntity;
import com.minicoze.server.modelmanagement.mapper.ModelConfigMapper;
import com.minicoze.server.modelmanagement.mapper.ModelProviderMapper;
import com.minicoze.server.modelmanagement.service.ModelProviderService;
import com.minicoze.server.modelmanagement.vo.ModelProviderListVO;
import com.minicoze.server.modelmanagement.vo.ModelProviderVO;

/**
 * 服务商业务实现。
 *
 * <p><b>权限口径（docs/13 D14，已确认）</b>：JWT 只发 {@code ROLE_USER}，没有管理员角色，
 * <b>写操作一律校验「创建者本人」</b>。
 *
 * <p>内置服务商的 {@code created_by = 0}，按该规则不存在「本人」→ <b>内置服务商只读</b>：
 * 改 / 删一律 {@code 44008}。需要调整内置服务商时，业务侧的做法是"新建一个自定义服务商"
 * （{@code is_builtin = false}，可自由改 base_url），而不是放开内置写权限。
 * 后续若引入管理员，只需在 {@link #assertWritable} 放开一处。
 */
@Service
public class ModelProviderServiceImpl implements ModelProviderService {

    private static final String DEFAULT_PROTOCOL = "openai";
    /** 已支持的接入协议。新增协议时还要同步 ck_model_provider_protocol 与探活分支 */
    private static final Set<String> ALLOWED_PROTOCOLS = Set.of("openai", "anthropic");
    private static final String STATUS_ACTIVE = "active";

    private final ModelProviderMapper modelProviderMapper;
    private final ModelConfigMapper modelConfigMapper;
    private final BaseUrlValidator baseUrlValidator;

    public ModelProviderServiceImpl(ModelProviderMapper modelProviderMapper,
                                    ModelConfigMapper modelConfigMapper,
                                    BaseUrlValidator baseUrlValidator) {
        this.modelProviderMapper = modelProviderMapper;
        this.modelConfigMapper = modelConfigMapper;
        this.baseUrlValidator = baseUrlValidator;
    }

    @Override
    public ModelProviderListVO list(String status, Boolean includeDisabled, String keyword, Long viewerId) {
        String effectiveStatus = trimToNull(status);
        if (effectiveStatus == null && !Boolean.TRUE.equals(includeDisabled)) {
            // 接口文档 3.1：默认只返回 active
            effectiveStatus = STATUS_ACTIVE;
        }
        List<ModelProviderVO> list = modelProviderMapper
                .selectAliveList(effectiveStatus, trimToNull(keyword), viewerId)
                .stream()
                .map(ModelVoAssembler::provider)
                .toList();
        return new ModelProviderListVO(list.size(), list);
    }

    @Override
    public ModelProviderVO detail(Long id, Long viewerId) {
        ModelProviderEntity entity = requireAlive(id);
        // 内置 / 系统行（created_by = 0 或 NULL）对所有人可见；自定义服务商只有创建者能看
        if (viewerId != null && !isVisibleTo(entity, viewerId)) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "服务商不存在或已停用");
        }
        return ModelVoAssembler.provider(entity);
    }

    @Override
    @Transactional
    public ModelProviderVO create(ModelProviderCreateDTO dto, Long userId) {
        String protocol = trimToNull(dto.protocol());
        if (protocol == null) {
            protocol = DEFAULT_PROTOCOL;
        }
        // 业务规则 1：协议必须落在已支持集合内。放开 anthropic 是因为二期要接
        // Anthropic Messages（/messages + x-api-key + anthropic-version），
        // 与 OpenAI 兼容协议在调用方式上完全不同，不能"存了当 openai 用"。
        if (!ALLOWED_PROTOCOLS.contains(protocol.toLowerCase(Locale.ROOT))) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "仅支持 openai / anthropic 协议，当前为：" + protocol);
        }
        protocol = protocol.toLowerCase(Locale.ROOT);

        String code = dto.code().trim().toLowerCase(Locale.ROOT);
        if (modelProviderMapper.countByCodeIncludeDeleted(code) > 0) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "服务商编码已存在：" + code);
        }
        String baseUrl = baseUrlValidator.validate(dto.baseUrl(), "baseUrl");

        LocalDateTime now = LocalDateTime.now();
        ModelProviderEntity entity = new ModelProviderEntity();
        entity.setCode(code);
        entity.setName(dto.name().trim());
        entity.setProtocol(protocol);
        entity.setBaseUrl(baseUrl);
        entity.setIcon(trimToNull(dto.icon()));
        entity.setDescription(trimToNull(dto.description()));
        entity.setIsBuiltin(Boolean.FALSE);
        entity.setCreatedBy(userId);
        entity.setCreatedAt(now);
        entity.setUpdatedAt(now);
        entity.setStatus(STATUS_ACTIVE);

        try {
            modelProviderMapper.insert(entity);
        } catch (DuplicateKeyException ex) {
            // 并发下预检查会漏，靠 uk_model_provider_code 兜底
            throw new BusinessException(ErrorCode.PARAM_INVALID, "服务商编码已存在：" + code);
        }
        return ModelVoAssembler.provider(entity);
    }

    @Override
    @Transactional
    public ModelProviderVO update(Long id, ModelProviderUpdateDTO dto, Long userId) {
        ModelProviderEntity current = requireAlive(id);
        // 内置服务商在这里直接 44008（只读），不再往下走字段级判断
        assertWritable(current, userId);

        // code / protocol 是跨模块契约（agent_version.model_provider 按 code 等值匹配），任何服务商都不许改
        if (dto.code() != null && !dto.code().isBlank()
                && !dto.code().trim().equalsIgnoreCase(current.getCode())) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "服务商编码不可修改");
        }
        if (dto.protocol() != null && !dto.protocol().isBlank()
                && !dto.protocol().trim().equalsIgnoreCase(current.getProtocol())) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "服务商协议不可修改");
        }

        LambdaUpdateWrapper<ModelProviderEntity> update = Wrappers.<ModelProviderEntity>lambdaUpdate()
                .eq(ModelProviderEntity::getId, id)
                .isNull(ModelProviderEntity::getDeletedAt)
                .set(ModelProviderEntity::getUpdatedAt, LocalDateTime.now());

        if (dto.name() != null && !dto.name().isBlank()) {
            update.set(ModelProviderEntity::getName, dto.name().trim());
        }
        if (dto.baseUrl() != null) {
            // base_url 列 NOT NULL：传空串不允许（与模型配置的"可继承"不同）
            String baseUrl = baseUrlValidator.validate(dto.baseUrl(), "baseUrl");
            if (baseUrl == null) {
                throw new BusinessException(ErrorCode.PARAM_INVALID, "baseUrl 不能为空");
            }
            update.set(ModelProviderEntity::getBaseUrl, baseUrl);
        }
        if (dto.icon() != null) {
            update.set(ModelProviderEntity::getIcon, trimToNull(dto.icon()));
        }
        if (dto.description() != null) {
            update.set(ModelProviderEntity::getDescription, trimToNull(dto.description()));
        }
        if (dto.status() != null && !dto.status().isBlank()) {
            update.set(ModelProviderEntity::getStatus, dto.status().trim());
        }

        modelProviderMapper.update(null, update);
        return ModelVoAssembler.provider(requireAlive(id));
    }

    @Override
    @Transactional
    public void delete(Long id, Long userId) {
        ModelProviderEntity current = requireAlive(id);
        // 内置服务商已在 assertWritable 内拦成 44008
        assertWritable(current, userId);
        if (modelConfigMapper.countAliveByProvider(current.getCode()) > 0) {
            throw new BusinessException(ErrorCode.RESOURCE_IN_USE, "该服务商下仍有未删除的模型，禁止删除");
        }
        LocalDateTime now = LocalDateTime.now();
        modelProviderMapper.update(null, Wrappers.<ModelProviderEntity>lambdaUpdate()
                .eq(ModelProviderEntity::getId, id)
                .isNull(ModelProviderEntity::getDeletedAt)
                .set(ModelProviderEntity::getDeletedAt, now)
                .set(ModelProviderEntity::getUpdatedAt, now));
    }

    /** 可见性：内置、系统行（created_by = 0 / NULL）、或本人创建 */
    private static boolean isVisibleTo(ModelProviderEntity entity, Long viewerId) {
        if (entity.builtin()) {
            return true;
        }
        Long owner = entity.getCreatedBy();
        return owner == null || owner == 0L || owner.equals(viewerId);
    }

    private ModelProviderEntity requireAlive(Long id) {
        ModelProviderEntity entity = modelProviderMapper.selectAliveById(id);
        if (entity == null) {
            // D2：不新增 40403，复用通用 40400 + 精确文案
            throw new BusinessException(ErrorCode.NOT_FOUND, "服务商不存在或已停用");
        }
        return entity;
    }

    /**
     * 写权限：只有创建者本人。
     *
     * <p>内置服务商 {@code created_by = 0}，没有「本人」→ 只读 44008。
     * 管理员角色落地后在这里加一条 {@code ROLE_ADMIN} 放行即可，业务代码不用动。
     */
    private void assertWritable(ModelProviderEntity entity, Long userId) {
        if (entity.builtin()) {
            throw new BusinessException(ErrorCode.BUILTIN_PROVIDER_IMMUTABLE,
                    "内置服务商由系统维护，不可修改或删除；如需自定义请新建服务商");
        }
        if (entity.getCreatedBy() != null && !entity.getCreatedBy().equals(userId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权操作他人创建的服务商");
        }
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
