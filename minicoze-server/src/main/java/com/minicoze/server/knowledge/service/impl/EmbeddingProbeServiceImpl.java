package com.minicoze.server.knowledge.service.impl;

import com.minicoze.server.knowledge.service.EmbeddingProbeService;
import com.minicoze.server.knowledge.service.ModelCatalogClient;
import com.minicoze.server.knowledge.vo.EmbeddingProbeVO;
import com.minicoze.server.knowledge.vo.ModelEmbeddingProbeVO;
import com.minicoze.server.knowledge.support.KbConfigValidator;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 探活实现：模型目录走模型管理 HTTP 列表，向量化走直连服务商。
 *
 * <p>两条链路各自报可达性：目录挂了不影响直连，Key 没下发也不影响目录。
 */
@Service
public class EmbeddingProbeServiceImpl implements EmbeddingProbeService {

    private static final Logger log = LoggerFactory.getLogger(EmbeddingProbeServiceImpl.class);

    private final ModelCatalogClient modelCatalogClient;
    private final DirectEmbedder directEmbedder;

    public EmbeddingProbeServiceImpl(ModelCatalogClient modelCatalogClient, DirectEmbedder directEmbedder) {
        this.modelCatalogClient = modelCatalogClient;
        this.directEmbedder = directEmbedder;
    }

    @Override
    public EmbeddingProbeVO probe() {
        List<ModelCatalogClient.EmbeddingModel> models;
        boolean listReachable;
        try {
            models = modelCatalogClient.listEmbeddingModelsFresh();
            listReachable = true;
        } catch (Exception e) {
            log.warn("[knowledge] embedding 探活：模型列表不可达：{}", e.getMessage());
            models = List.of();
            listReachable = false;
        }
        boolean embedReachable = false;
        if (listReachable && !models.isEmpty()) {
            ModelCatalogClient.EmbeddingModel first = models.get(0);
            try {
                directEmbedder.embedOnce(first.id(), first.embeddingDim(), List.of("ping"));
                embedReachable = true;
            } catch (Exception e) {
                log.warn("[knowledge] embedding 探活：直连向量化不可达：{}", e.getMessage());
            }
        }
        boolean reachable = listReachable && embedReachable && !models.isEmpty();
        log.debug("[knowledge] embedding 探活结果 list={} embed={} count={} reachable={}",
                listReachable, embedReachable, models.size(), reachable);
        return new EmbeddingProbeVO(listReachable, embedReachable, models.size());
    }

    @Override
    public ModelEmbeddingProbeVO probeModel(Long modelConfigId, Integer dim) {
        ModelCatalogClient.EmbeddingModel model;
        try {
            model = modelCatalogClient.requireEmbeddingModel(modelConfigId);
        } catch (Exception e) {
            // 模型不存在/已停用/非 embedding 类型：都是「这个模型不能用」
            return new ModelEmbeddingProbeVO(
                    String.valueOf(modelConfigId), null, dim, false, e.getMessage());
        }
        int useDim;
        try {
            useDim = KbConfigValidator.checkEmbeddingDim(dim, model.embeddingDim(), model.embeddingDims());
        } catch (Exception e) {
            return new ModelEmbeddingProbeVO(
                    String.valueOf(modelConfigId), model.modelName(), dim, false, e.getMessage());
        }
        try {
            directEmbedder.embedOnce(model.id(), useDim, List.of("ping"));
            return new ModelEmbeddingProbeVO(
                    String.valueOf(modelConfigId), model.modelName(), useDim, true, null);
        } catch (Exception e) {
            log.warn("[knowledge] embedding 模型探活失败 modelConfigId={} dim={}：{}",
                    modelConfigId, useDim, e.getMessage());
            return new ModelEmbeddingProbeVO(
                    String.valueOf(modelConfigId), model.modelName(), useDim, false, e.getMessage());
        }
    }
}
