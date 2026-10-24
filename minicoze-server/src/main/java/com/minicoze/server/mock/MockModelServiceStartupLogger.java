package com.minicoze.server.mock;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * mock 启用时，在启动日志里把<b>RAG 客户端必须使用的 base-url 原样打出来</b>。
 *
 * <p><b>为什么需要它</b>：mock 的端点挂在 {@code /mock-model-service/**}
 * （刻意不占位基础 D 的 {@code /models}、{@code /internal/models/{id}/embeddings}），
 * 而 {@code minicoze.model-service.base-url} 的默认值是 {@code http://localhost:8080/api}——
 * 直接用默认值，RAG 客户端会打到 {@code /api/models} 上拿到 404，
 * 报出来的却是「base-url 配错」这种含糊话，联调的人根本想不到还要加 {@code /mock-model-service}。
 * 启动时把正确地址打出来（端口按实际 {@code server.port} 展开），照抄即可。
 *
 * <p><b>只动 mock 包</b>：不修改基础层的 {@code config/SecurityConfig}、RAG 客户端或任何非 mock 生产类。
 *
 * <p>开关关闭时本类根本不注册（{@code @ConditionalOnProperty}），不产生任何日志。
 */
@Component
@ConditionalOnProperty(name = "minicoze.mock.model-service.enabled", havingValue = "true")
public class MockModelServiceStartupLogger {

    private static final Logger log = LoggerFactory.getLogger(MockModelServiceStartupLogger.class);

    /** mock 端点在应用内的路径前缀（与 {@code MockModelServiceController} 的 @RequestMapping 一致） */
    static final String MOCK_PATH = "/mock-model-service";

    private final Environment environment;

    public MockModelServiceStartupLogger(Environment environment) {
        this.environment = environment;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        String baseUrl = requiredBaseUrl();
        log.info("[minicoze-server] 模型管理 mock 已启用：RAG 客户端 minicoze.model-service.base-url 必须设为 {}", baseUrl);
        String configured = environment.getProperty("minicoze.model-service.base-url", "");
        if (!configured.endsWith(MOCK_PATH)) {
            log.warn("[minicoze-server] 当前 minicoze.model-service.base-url={} 未指向 mock 路径，"
                            + "RAG 调列表接口会拿到 404；请改为 {}", configured, baseUrl);
        }
    }

    /**
     * 计算 mock 场景下必须配置的 base-url：{@code http://localhost:{port}{context-path}/mock-model-service}。
     *
     * <p>端口取实际 {@code server.port}（不是 8080 时也照实打出来），context-path 取
     * {@code server.servlet.context-path}（默认 {@code /api}）。
     */
    String requiredBaseUrl() {
        int port = environment.getProperty("server.port", Integer.class, 8080);
        String contextPath = environment.getProperty("server.servlet.context-path", "/api");
        if (contextPath == null) {
            contextPath = "";
        }
        contextPath = contextPath.trim();
        if (!contextPath.isEmpty() && !contextPath.startsWith("/")) {
            contextPath = "/" + contextPath;
        }
        while (contextPath.endsWith("/")) {
            contextPath = contextPath.substring(0, contextPath.length() - 1);
        }
        return "http://localhost:" + port + contextPath + MOCK_PATH;
    }
}
