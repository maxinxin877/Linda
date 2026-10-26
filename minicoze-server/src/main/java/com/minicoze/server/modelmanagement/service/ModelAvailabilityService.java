package com.minicoze.server.modelmanagement.service;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import com.minicoze.server.modelmanagement.vo.ModelAvailabilityVO;
import com.minicoze.server.modelmanagement.vo.ModelConfigVO;

/**
 * 模型可用性校验 —— 本模块对其他模块暴露的唯一契约。
 *
 * <p>为什么单独建接口而不是让调用方用 {@link ModelConfigService}：
 * 后者带 create / update / delete，跨模块暴露管理能力容易被误用；
 * 这里只回答"这个模型能不能用"，职责单一，也便于 grep 出所有依赖方。
 *
 * <p>🔴 调用方<b>不要</b>自己查 {@code model_config} / {@code model_provider}
 * （docs/08 §2.2 禁止跨模块直接引用对方表）。
 *
 * <p>「可用」= 配置未软删 + 配置启用 + 服务商存在 + 服务商启用。
 */
public interface ModelAvailabilityService {

    /**
     * 按 id 校验并返回模型信息（不含任何密钥字段）。
     *
     * @throws com.minicoze.server.common.exception.BusinessException
     *         40401 配置不存在 / 44007 模型停用 / 40400 服务商不可用
     */
    ModelConfigVO requireUsable(Long modelConfigId);

    /**
     * 按 Agent 快照（providerCode + modelName）查是否还有可用配置。
     *
     * <p>语义是「<b>至少有一个</b>可用」：同一用户可以给同一 provider + modelName 建多条配置
     * （不同环境 / 不同 Key），本方法只回答"还有没有能用的"，
     * <b>不能用来定位具体那条 Key</b> —— 运行时必须用 {@code modelConfigId}。
     *
     * @return 空表示没有可用配置
     */
    Optional<ModelConfigVO> findUsable(String providerCode, String modelName);

    /**
     * 批量体检：一次 IN 查询，返回逐个结果与原因（不抛异常）。
     *
     * @param modelConfigIds 上限 100，超出抛 40000
     */
    List<ModelAvailabilityVO> checkUsable(Collection<Long> modelConfigIds);
}
