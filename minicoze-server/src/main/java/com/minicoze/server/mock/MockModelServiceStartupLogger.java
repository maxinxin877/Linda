package com.minicoze.server.mock;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * mock 启用时，在启动日志里说清<b>mock 现在替的是哪一跳</b>。
 *
 * <p>🔴 <b>mock 不再替模型目录</b>：模型目录已改为进程内调用基础 D
 * （{@code ModelManagementCatalogProvider}），mock 的 HTTP 列表端点随之删除。
 * mock 现在只替<b>模型服务商</b>那一跳：凭据由
 * {@link MockEmbeddingCredentialProvider} 下发（指向本进程的 mock 服务商），
 * 向量由 {@link MockEmbeddingProviderController} 出。
 *
 * <p>因此启用 mock 后，模型目录里仍然需要<b>真实存在</b>的 embedding 模型
 * （在模型管理里建好），否则建库校验会判 40401。
 *
 * <p>开关关闭时本类根本不注册（{@code @ConditionalOnProperty}），不产生任何日志。
 */
@Component
@ConditionalOnProperty(name = "minicoze.mock.model-service.enabled", havingValue = "true")
public class MockModelServiceStartupLogger {

    private static final Logger log = LoggerFactory.getLogger(MockModelServiceStartupLogger.class);

    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        log.info("[minicoze-server] 模型服务商 mock 已启用：凭据与向量走本进程 mock 端点，"
                + "模型目录仍来自真实模型管理（需先在模型管理里建好 embedding 模型，否则建库判 40401）");
    }
}
