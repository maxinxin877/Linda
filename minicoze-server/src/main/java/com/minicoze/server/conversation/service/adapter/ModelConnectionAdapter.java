package com.minicoze.server.conversation.service.adapter;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.conversation.service.ModelConnectionProvider;
import com.minicoze.server.modelmanagement.service.ModelGatewayService;
import com.minicoze.server.modelmanagement.vo.ModelCredentialsVO;

/**
 * 模型连接适配器：把基础 D 的 ModelGatewayService 接到核心 E 的 ModelConnectionProvider 端口。
 * 跨模块 import 只允许出现在 adapter 包，装配侧 AgentConfigServiceImpl 只见端口。
 * 依赖用 ObjectProvider 而不是构造器直注入，是启动期硬约束：基础 D 的 ApiKeyCryptoServiceImpl
 * 在没配 MODEL_API_KEY_AES_KEY 时构造即抛异常，直注入会让「只想跑对话、不碰模型管理」的人
 * 也起不来。延迟拿之后，密钥缺失时对话照常启动，真要用凭据才报错。
 * 不做任何可用性判断：软删 / 停用 / 服务商不可用全由 ModelGatewayService 内部判定，
 * 这里再判一次就是第二次定义规则。
 * 异常原样上抛，不吞成 null：基础 D 的码更精确（停用 44007、服务商不可用 40400、
 * 配置不存在 40401），吞掉会让上层统一报成「模型配置不存在或已停用」。
 * 不打任何含 apiKey 的日志，连长度都不打。
 */
@Component
public class ModelConnectionAdapter implements ModelConnectionProvider {

    private static final Logger log = LoggerFactory.getLogger(ModelConnectionAdapter.class);

    private final ObjectProvider<ModelGatewayService> modelGatewayServiceProvider;

    public ModelConnectionAdapter(ObjectProvider<ModelGatewayService> modelGatewayServiceProvider) {
        this.modelGatewayServiceProvider = modelGatewayServiceProvider;
    }

    @Override
    public ModelConnection get(Long modelConfigId) {
        // id 为空是「草稿态/未配置」，不是错误，返回 null 让上层走空配置
        if (modelConfigId == null) {
            return null;
        }

        // 基础 D 的 Bean 可能因配置缺失没装配上，此时必须明确报错而不是返回 null ——
        // 返回 null 会被上层解释成「模型不存在」，把配置事故伪装成业务错误
        ModelGatewayService gateway = modelGatewayServiceProvider.getIfAvailable();
        if (gateway == null) {
            log.error("[model-connection-adapter] ModelGatewayService 不可用"
                    + "（通常是未配置 MODEL_API_KEY_AES_KEY），无法解密凭据 modelConfigId={}",
                    modelConfigId);
            throw new BusinessException(
                    ErrorCode.MODEL_CONFIG_NOT_FOUND,
                    "模型凭据服务不可用（请检查基础 D 的加密密钥配置）: " + modelConfigId);
        }

        ModelCredentialsVO credentials = gateway.credentials(modelConfigId);
        // 契约上「不可用」应以异常表达，但这是跨模块边界，不能把隐式假设留在链路上：
        // 若哪天基础 D 改成返回 null，这里会静默变成 NPE，错误现场离真正原因很远。
        // 与 gateway == null 走同一个码：同属「凭据拿不到」这一类。
        if (credentials == null) {
            log.error("[model-connection-adapter] 基础 D 未返回凭据（应为异常而非 null）"
                    + " modelConfigId={}", modelConfigId);
            throw new BusinessException(ErrorCode.MODEL_CONFIG_NOT_FOUND,
                    "模型凭据不存在或已停用: " + modelConfigId);
        }

        log.info("[model-connection-adapter] 取得模型连接 modelConfigId={} modelName={} protocol={}",
                modelConfigId, credentials.modelName(), credentials.protocol());

        return new ModelConnection(
                credentials.baseUrl(),
                credentials.modelName(),
                credentials.apiKey(),
                // protocol 必须透传：丢掉它，anthropic 模型会被按 OpenAI 的
                // 端点与鉴权去调，报 404 / 401 却看不出根因。
                credentials.protocol());
    }
}