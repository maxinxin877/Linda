package com.minicoze.server.modelmanagement.service.impl;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.minicoze.server.modelmanagement.entity.ModelConfigEntity;
import com.minicoze.server.modelmanagement.entity.ModelProviderEntity;
import com.minicoze.server.modelmanagement.mapper.ModelConfigMapper;
import com.minicoze.server.modelmanagement.mapper.ModelProviderMapper;
import com.minicoze.server.modelmanagement.service.ApiKeyCryptoService;
import com.minicoze.server.modelmanagement.service.ModelGatewayService;
import com.minicoze.server.modelmanagement.vo.ModelCredentialsVO;
import com.minicoze.server.security.TraceIdContext;

/**
 * 执行面实现：解析模型配置并下发调用凭据。
 *
 * <p>2026-10-25 起本模块<b>不再代调上游</b>：
 * <ul>
 *   <li>对话：调用方拿 {@code baseUrl + apiKey + modelName} 自己请求 {@code /chat/completions}；</li>
 *   <li>向量化：同理，调用方自己请求 {@code /embeddings}。</li>
 * </ul>
 * 因此这里没有任何 HTTP 客户端，只做「查配置 → 解密 Key → 组装出参」。
 */
@Service
public class ModelGatewayServiceImpl implements ModelGatewayService {

    private static final Logger log = LoggerFactory.getLogger(ModelGatewayServiceImpl.class);

    private final ModelConfigMapper modelConfigMapper;
    private final ModelProviderMapper modelProviderMapper;
    private final ApiKeyCryptoService apiKeyCryptoService;

    public ModelGatewayServiceImpl(ModelConfigMapper modelConfigMapper,
                                   ModelProviderMapper modelProviderMapper,
                                   ApiKeyCryptoService apiKeyCryptoService) {
        this.modelConfigMapper = modelConfigMapper;
        this.modelProviderMapper = modelProviderMapper;
        this.apiKeyCryptoService = apiKeyCryptoService;
    }

    @Override
    public ModelCredentialsVO credentials(Long modelConfigId) {
        ModelConfigEntity config = modelConfigMapper.selectAliveById(modelConfigId);
        ModelProviderEntity provider = config == null
                ? null : modelProviderMapper.selectAliveByCode(config.getProviderCode());

        // 可用性判定统一走 ModelUsabilityRules：配置存在 / 配置启用 / 服务商存在 / 服务商启用
        ModelUsabilityRules.assertUsable(config, provider);

        // 业务规则 8：base_url 为空时继承服务商默认地址
        String baseUrl = (config.getBaseUrl() == null || config.getBaseUrl().isBlank())
                ? provider.getBaseUrl() : config.getBaseUrl();
        String apiKey = apiKeyCryptoService.decrypt(config.getApiKeyCipher(), config.getApiKeyIv());

        // 🔴 只记 id 与 traceId，绝不记录 apiKey（也不记长度）
        log.info("[model-gateway] 下发明文凭据 modelConfigId={} modelType={} provider={} traceId={}",
                modelConfigId, config.getModelType(), config.getProviderCode(), TraceIdContext.get());

        return new ModelCredentialsVO(
                String.valueOf(config.getId()),
                config.getModelName(),
                config.getModelType(),
                provider.getProtocol(),
                baseUrl,
                apiKey);
    }
}
