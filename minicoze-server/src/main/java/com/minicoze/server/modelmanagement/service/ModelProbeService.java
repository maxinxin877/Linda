package com.minicoze.server.modelmanagement.service;

import com.minicoze.server.modelmanagement.vo.ModelProbeResultVO;

/**
 * 模型连通性探活（诊断动作）。
 *
 * <p>与执行面（{@link ModelGatewayService}）的区别：执行面是"业务调用"，失败抛异常；
 * 探活是"诊断"，失败是<b>结论</b>，不抛异常，方便前端一格展示。
 */
public interface ModelProbeService {

    /**
     * 对单个模型配置发起一次最小真实调用（前端调用：模型管理页 / Agent 编辑页）。
     *
     * <p>🔴 <b>不做「可用性」前置</b>（不判 model / provider 的 status）：
     * 停用的模型也要能探活，否则用户无法在启用前验证 Key。
     * 停用状态只体现在 {@code reason}（{@code MODEL_DISABLED} / {@code PROVIDER_DISABLED}）。
     *
     * @param userId 当前登录用户，用于「仅创建者本人」校验
     * @throws com.minicoze.server.common.exception.BusinessException
     *         40401 不存在 / 40300 非创建者 / 42900 频控
     */
    ModelProbeResultVO probe(Long modelConfigId, Long userId);

    /**
     * 内部调用：<b>跳过 owner 校验</b>，供同进程模块（核心 A 保存/发布时的可选强校验）使用。
     *
     * <p>🔴 <b>不得暴露成 HTTP</b>：一旦放开，等于任何调用方都能拿别人的 Key 打上游。
     * 只允许包内或受控 adapter 调用，不要加到 Controller 上。
     *
     * @throws com.minicoze.server.common.exception.BusinessException 40401 不存在 / 42900 频控
     */
    ModelProbeResultVO probeForInternal(Long modelConfigId);
}
