package com.minicoze.server.knowledge.acceptance;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.minicoze.server.knowledge.support.ModelConfigFixtures;
import com.minicoze.server.knowledge.support.RagInfraTestBase;
import com.minicoze.server.mock.MockModelCatalog;
import java.io.IOException;
import java.net.ServerSocket;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * mock 端到端验收：建库 → 登记文档 → 异步索引（向量来自本进程 mock 服务商）→ 检索。
 *
 * <p>🔴 新架构下的链路：
 * <ul>
 *   <li>模型目录：走生产 {@code ModelManagementCatalogProvider}（进程内查真表
 *       {@code model_config} / {@code model_provider}），用 {@link ModelConfigFixtures} 塞行；</li>
 *   <li>凭据：mock 开关开着时，{@code MockEmbeddingCredentialProvider} 从
 *       {@link MockModelCatalog} 读元数据，把 baseUrl 指向本进程的
 *       {@code /api/mock-model-service/provider/v1/embeddings}；</li>
 *   <li>向量：{@code MockEmbeddingProviderController} 出 OpenAI 兼容报文。</li>
 * </ul>
 *
 * <p>真表 seed 的模型 id 与 {@link MockModelCatalog} 的 5 条一一对应：
 * 目录查真表 → 建库校验通过；向量化时 MockEmbeddingCredentialProvider 按同一 id 查固定目录 → 下发凭据。
 *
 * <p>🔴 <b>本用例需要 Docker</b>：{@link RagInfraTestBase} 用 Testcontainers 起真实
 * pgvector（{@code pgvector/pgvector:pg16}）跑 Flyway 迁移。本机 Docker 未启动，
 * <b>该用例在本环境无法执行</b>（只能编译通过），属于环境限制而非用例缺陷。
 */
@DisplayName("mock 端到端验收（真表目录 + mock 服务商）")
class MockModelServiceAcceptanceTest extends RagInfraTestBase {

    /** mock 目录里的 4 条（见 MockModelCatalog） */
    private static final String MODEL_ACTIVE_1024 = MockModelCatalog.ID_ACTIVE_1024;
    private static final String MODEL_DISABLED = MockModelCatalog.ID_DISABLED;
    private static final String MODEL_ACTIVE_1536 = MockModelCatalog.ID_ACTIVE_1536;
    private static final String MODEL_CHAT = MockModelCatalog.ID_CHAT;

    /** 检索用的文本：关键词全部落在 mock 的「退货售后」主题上，与 query 同主题 */
    private static final String POLICY_TEXT = """
            本店支持无理由退货。退货申请需在签收后七日内提交，退款原路返回；
            换货需商品完好，售后流程与政策以页面公示为准。""";

    private static final String QUERY = "退货政策";

    /** mock 服务商用的 provider code（与 MockModelCatalog 里的 providerCode 一致） */
    private static final String PROVIDER_CODE = "mock";

    /** 固定端口：mock 与被测应用同进程，server.port 必须在上下文启动前就确定 */
    private static final int MOCK_PORT = freePort();

    @DynamicPropertySource
    static void mockProperties(DynamicPropertyRegistry registry) {
        registry.add("server.port", () -> String.valueOf(MOCK_PORT));
        registry.add("minicoze.mock.model-service.enabled", () -> "true");
    }

    @BeforeEach
    void seedRealCatalogRows() {
        ModelConfigFixtures.seedProvider(jdbc, PROVIDER_CODE, "mock 服务商",
                "http://localhost:" + MOCK_PORT + "/api/mock-model-service/provider/v1", "active");
        seedModel(MockModelCatalog.ID_ACTIVE_1024, "Mock 通义千问 text-embedding-v4",
                "text-embedding-v4", "embedding", 1024, "active");
        seedModel(MockModelCatalog.ID_DISABLED, "Mock 停用嵌入模型",
                "text-embedding-v4-off", "embedding", 1024, "disabled");
        seedModel(MockModelCatalog.ID_ACTIVE_1536, "Mock 1536 维嵌入模型",
                "text-embedding-v3", "embedding", 1536, "active");
        seedModel(MockModelCatalog.ID_CHAT, "Mock 对话模型",
                "qwen-plus", "chat", null, "active");
    }

    private void seedModel(String id, String name, String modelName,
                           String modelType, Integer dim, String status) {
        ModelConfigFixtures.seedModel(jdbc, Long.parseLong(id), PROVIDER_CODE,
                name, modelName, modelType, dim, status);
    }

    @Test
    @DisplayName("建库→登记文档→READY→有向量→检索命中（mock 向量过默认阈值 0.7）")
    void mockDrivesTheWholeRagPipeline() {
        // 1) 用 mock 的 active 1024 维模型建库
        Resp created = post("/knowledge-bases",
                Map.of("name", "Mock 退货政策库", "embeddingModelId", MODEL_ACTIVE_1024));
        assertThat(created.code()).as("create kb: %s", created.body()).isZero();
        String kbId = created.data().path("kbId").asText();
        assertThat(created.data().path("embeddingModel").asText()).isEqualTo("text-embedding-v4");
        assertThat(created.data().path("embeddingDim").asInt()).isEqualTo(1024);
        assertThat(created.data().path("embeddingModelId").asText()).isEqualTo(MODEL_ACTIVE_1024);

        // 2) 登记文本文档，等异步索引到 READY
        String docId = registerTextDoc(kbId, "refund-policy-" + System.nanoTime() + ".txt", POLICY_TEXT);
        JsonNode status = awaitDocStatus(docId, "READY", "FAILED");
        assertThat(status.path("status").asText()).as("doc %s status: %s", docId, status).isEqualTo("READY");

        // 3) 切片确实落了向量
        assertThat(vectorCount(docId)).isGreaterThan(0L);

        // 4) 检索测试：默认阈值 0.7 下必须命中，且首条切片含「退货」
        Resp retrieved = post("/knowledge-bases/" + kbId + "/retrieve-test",
                Map.of("query", QUERY, "minScore", 0.7));
        assertThat(retrieved.code()).as("retrieve-test: %s", retrieved.body()).isZero();
        assertThat(retrieved.data().path("returnedCount").asInt()).isGreaterThan(0);
        JsonNode hits = retrieved.data().path("hits");
        assertThat(hits.isArray()).isTrue();
        assertThat(hits.get(0).path("content").asText()).contains("退货");
        assertThat(hits.get(0).path("score").asDouble()).isGreaterThanOrEqualTo(0.7d);
    }

    @Test
    @DisplayName("建库校验对齐真表 4 条：停用 44007 / chat 40000 / 1536 维可建库")
    void createKbValidationAgainstRealCatalog() {
        Resp disabled = post("/knowledge-bases",
                Map.of("name", "Mock-停用模型", "embeddingModelId", MODEL_DISABLED));
        assertThat(disabled.status()).isEqualTo(200);
        assertThat(disabled.code()).isEqualTo(44007);

        // 维度限制已放开：1536 维模型可以建库，维度按建库时的模型冻结
        Resp dim1536 = post("/knowledge-bases",
                Map.of("name", "Mock-1536 维", "embeddingModelId", MODEL_ACTIVE_1536));
        assertThat(dim1536.status()).isEqualTo(200);
        assertThat(dim1536.code()).isZero();
        assertThat(dim1536.data().path("embeddingDim").asInt()).isEqualTo(1536);

        Resp chat = post("/knowledge-bases",
                Map.of("name", "Mock-对话模型", "embeddingModelId", MODEL_CHAT));
        assertThat(chat.status()).isEqualTo(200);
        assertThat(chat.code()).isEqualTo(40000);
    }

    @Test
    @DisplayName("1536 维知识库：建库→文档→READY→向量 1536 维→检索命中")
    void nonDefaultDimensionWorksEndToEnd() {
        Resp created = post("/knowledge-bases",
                Map.of("name", "Mock-1536 维库", "embeddingModelId", MODEL_ACTIVE_1536));
        assertThat(created.code()).as("create kb: %s", created.body()).isZero();
        String kbId = created.data().path("kbId").asText();
        assertThat(created.data().path("embeddingDim").asInt()).isEqualTo(1536);

        String docId = registerTextDoc(kbId, "policy-1536-" + System.nanoTime() + ".txt", POLICY_TEXT);
        JsonNode status = awaitDocStatus(docId, "READY", "FAILED");
        assertThat(status.path("status").asText()).as("doc %s status: %s", docId, status).isEqualTo("READY");

        // 落库的向量确实是 1536 维（不是被截成 1024）
        Integer dim = jdbc.queryForObject(
                "SELECT dim FROM chunk_vector cv JOIN knowledge_chunk c ON c.id = cv.chunk_id "
                        + "WHERE c.document_id = ? LIMIT 1", Integer.class, Long.valueOf(docId));
        assertThat(dim).isEqualTo(1536);

        Resp retrieved = post("/knowledge-bases/" + kbId + "/retrieve-test",
                Map.of("query", QUERY, "minScore", 0.7));
        assertThat(retrieved.code()).as("retrieve-test: %s", retrieved.body()).isZero();
        assertThat(retrieved.data().path("returnedCount").asInt()).isGreaterThan(0);
    }

    /** 取一个当前空闲的端口（绑定后立即释放，交给 Spring 的 Web 服务器使用） */
    private static int freePort() {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new IllegalStateException("无法获取空闲端口", e);
        }
    }
}
