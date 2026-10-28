package com.minicoze.server.conversation.service.adapter;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import com.minicoze.server.conversation.service.ModelConnectionProvider;
import com.minicoze.server.modelmanagement.service.ModelGatewayService;
import com.minicoze.server.modelmanagement.vo.ModelCredentialsVO;

/**
 * 模型连接适配器：把基础 D 的 {@link ModelGatewayService} 接到核心 E 的
 * {@link ModelConnectionProvider} 端口上。
 *
 * <p>至此核心 E 的模型连接<b>不再依赖 {@code DevLlmConfig} 的假数据</b>：
 * {@code agent_version.model_config_id → model_config → 解密 apiKey} 这条链真的通了。
 *
 * <p>🔴 <b>唯一允许 import {@code modelmanagement} 的位置</b>：与 {@code PluginToolAdapter} /
 * {@code WorkflowAdapter} 同理，跨模块引用只允许出现在 {@code conversation/service/adapter/}。
 * 装配侧（{@code AgentConfigServiceImpl}）只见端口，不见基础 D 的 Service。
 *
 * <h3>🔴 为什么依赖用 {@link ObjectProvider} 而不是构造器直注入</h3>
 *
 * <p>这不是风格选择，是<b>启动期硬约束</b>：基础 D 的 {@code ApiKeyCryptoServiceImpl}
 * 构造器 fail-fast——没配 {@code MODEL_API_KEY_AES_KEY}（或长度不是 32 字节）
 * 就直接抛异常，这是对的（密钥缺失必须立刻暴露，不能等用户点"新增模型"才 50001）。
 *
 * <p>但如果本类构造器直接注入 {@code ModelGatewayService}，就会形成一条
 * <b>「核心 E 适配器 → 网关 → 加密服务」的强依赖链</b>，后果是：
 * <b>一个只想跑对话、完全不碰模型管理的开发者，也会因为没配加密密钥而整个应用起不来。</b>
 * 2026-10-28 真实启动时就这么挂的（{@code UnsatisfiedDependencyException} 一路指向
 * {@code apiKeyCryptoServiceImpl}）。
 *
 * <p>改为 {@code ObjectProvider} 后语义变成「用的时候才拿，拿不到就报错」：
 * 装配期不再触碰加密服务，对话链路在密钥未配置时照常启动；
 * 真要用到某个模型凭据时才走 {@link #get(Long)}，此时没有实现 → 抛 40401 明确报错。
 *
 * <h3>🔴 本类不做任何「可用性判断」</h3>
 *
 * <p>配置是否软删、模型是否停用、服务商是否可用，全部由
 * {@code ModelGatewayService.credentials()} 内部经 {@code ModelUsabilityRules} 判定
 * （那是基础 D 的「唯一判定点」，见其类注释）。本类若再判一次，就是第二次定义这套规则——
 * {@code WorkflowAdapter} 曾因为重复判 status 被删过一轮，不重蹈。
 *
 * <h3>🔴 异常原样上抛，不吞成 null</h3>
 *
 * <p>端口注释写的是「不可用时返回 null，由核心 E 转 40401」，但基础 D 抛的码更精确：
 * 模型停用是 {@code 44007}、服务商不可用是 {@code 40400}、配置不存在是 {@code 40401}。
 * 若在这里 catch 成 null，上层 {@code AgentConfigServiceImpl.resolveConnection()}
 * 会把三种情况统一变成「模型配置不存在或已停用」，用户看不出到底哪儿错了。
 * 故本类只做格式转换，业务语义原样透传。
 *
 * <h3>🔴 apiKey 不进日志</h3>
 *
 * <p>本类不打任何含 key 的日志，连长度都不打（长度也是可观测信息）。
 */
@Component
public class ModelConnectionAdapter implements ModelConnectionProvider {

    private static final Logger log = LoggerFactory.getLogger(ModelConnectionAdapter.class);

    /**
     * 用 ObjectProvider 延迟获取：装配期不触碰加密服务，避免「没配 AES 密钥
     * 就整个应用起不来」。详见类注释。
     */
    private final ObjectProvider<ModelGatewayService> modelGatewayServiceProvider;

    public ModelConnectionAdapter(ObjectProvider<ModelGatewayService> modelGatewayServiceProvider) {
        this.modelGatewayServiceProvider = modelGatewayServiceProvider;
    }

    @Override
    public ModelConnection get(Long modelConfigId) {
        // 与端口契约一致：id 为空是「草稿态/未配置」，不是错误，返回 null 让上层走空配置
        if (modelConfigId == null) {
            return null;
        }

        // 🔴 基础 D 的 Bean 可能因配置缺失而没能装配（见类注释）。此时必须明确报错，
        //    不能返回 null —— 返回 null 会被上层解释成「模型不存在」，把配置事故伪装成业务错误。
        ModelGatewayService gateway = modelGatewayServiceProvider.getIfAvailable();
        if (gateway == null) {
            log.error("[model-connection-adapter] 基础 D 的 ModelGatewayService 不可用"
                    + "（通常是未配置 MODEL_API_KEY_AES_KEY），无法解密模型凭据 modelConfigId={}",
                    modelConfigId);
            throw new com.minicoze.server.common.exception.BusinessException(
                    com.minicoze.server.common.ErrorCode.MODEL_CONFIG_NOT_FOUND,
                    "模型凭据服务不可用（请检查基础 D 的加密密钥配置）: " + modelConfigId);
        }

        ModelCredentialsVO credentials = gateway.credentials(modelConfigId);

        // 🔴 只记 id 与模型名，绝不记 apiKey（连长度都不记）
        log.info("[model-connection-adapter] 取得模型连接 modelConfigId={} modelName={}",
                modelConfigId, credentials.modelName());

        return new ModelConnection(
                credentials.baseUrl(),
                credentials.modelName(),
                credentials.apiKey());
    }
}