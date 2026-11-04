package com.minicoze.server.modelmanagement.service.impl;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.modelmanagement.entity.ModelConfigEntity;
import com.minicoze.server.modelmanagement.entity.ModelProviderEntity;

/**
 * 「模型是否可用」的<b>唯一判定点</b>。
 *
 * <p>为什么单独抽出来：执行面网关、跨模块契约、探活、列表查询都要这套判断，
 * 各写一遍必然漂移（本次就发现网关漏了 provider.status、探活又自己写了一份）。
 * 规则调整只改这一个文件。
 *
 * <p>包内可见：不给模块外使用，外部只认 {@link com.minicoze.server.modelmanagement.service.ModelAvailabilityService}。
 */
final class ModelUsabilityRules {

    /** 不可用原因分类 */
    enum Unavailable {
        /** 可用 */
        NONE,
        /** 配置不存在 / 已软删 */
        CONFIG_MISSING,
        /** 模型停用 */
        CONFIG_DISABLED,
        /** 所属服务商不存在 / 已软删 */
        PROVIDER_MISSING,
        /** 所属服务商停用 */
        PROVIDER_DISABLED
    }

    private static final String STATUS_ACTIVE = "active";

    private ModelUsabilityRules() {
    }

    /**
     * 纯判定：不抛异常，供批量体检、探活、断言共用。
     *
     * <p>🔴 <b>服务商问题优先于模型问题</b>：两者同时停用时返回 {@link Unavailable#PROVIDER_DISABLED}，
     * 因为"整家服务商下架"是更根本的原因（只把模型改回启用也仍然不可用），
     * 探活展示这个原因才指得动用户。
     *
     * @param config   模型配置；{@code null} 表示查不到
     * @param provider 所属服务商；{@code null} 表示查不到
     */
    static Unavailable check(ModelConfigEntity config, ModelProviderEntity provider) {
        if (config == null) {
            return Unavailable.CONFIG_MISSING;
        }
        if (provider == null) {
            return Unavailable.PROVIDER_MISSING;
        }
        if (!STATUS_ACTIVE.equals(provider.getStatus())) {
            return Unavailable.PROVIDER_DISABLED;
        }
        if (!STATUS_ACTIVE.equals(config.getStatus())) {
            return Unavailable.CONFIG_DISABLED;
        }
        return Unavailable.NONE;
    }

    /** 不可用原因的展示文案；可用返回 null */
    static String reasonOf(Unavailable result) {
        return switch (result) {
            case NONE -> null;
            case CONFIG_MISSING -> "模型配置不存在或已删除";
            case CONFIG_DISABLED -> "模型已停用，不参与运行时调用";
            case PROVIDER_MISSING -> "模型所属服务商不存在或已删除";
            case PROVIDER_DISABLED -> "模型所属服务商已停用";
        };
    }

    /**
     * 断言可用，否则抛对应业务码。
     *
     * <p>码位口径（docs/13 D1–D3）：
     * 不存在 → {@code 40401}；模型停用 → {@code 44007}；
     * 服务商不存在/停用 → 通用 {@code 40400}（不占用 44002，它属知识库）。
     */
    static void assertUsable(ModelConfigEntity config, ModelProviderEntity provider) {
        Unavailable result = check(config, provider);
        switch (result) {
            case NONE -> {
                return;
            }
            case CONFIG_MISSING -> throw new BusinessException(ErrorCode.MODEL_CONFIG_NOT_FOUND);
            case CONFIG_DISABLED -> throw new BusinessException(
                    ErrorCode.MODEL_STATUS_ILLEGAL, reasonOf(result));
            case PROVIDER_MISSING, PROVIDER_DISABLED -> throw new BusinessException(
                    ErrorCode.NOT_FOUND, reasonOf(result));
        }
    }
}
