package com.minicoze.server.knowledge.acceptance;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.minicoze.server.knowledge.support.RagInfraTestBase;
import java.io.IOException;
import java.net.ServerSocket;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * 模型管理 mock（{@code com.minicoze.server.mock}）端到端验收。
 *
 * <p>跑通真实链路：<b>建库 → 登记文档 → 异步索引（向量来自 mock）→ 检索测试</b>，
 * 其中模型目录打到本进程内的 mock 服务（{@code /api/mock-model-service/models}），
 * 向量则由 mock 的<b>服务商</b>端点出（{@code /api/mock-model-service/provider/v1/embeddings}），
 * RAG 侧走的是真实的 {@code ModelCatalogClientImpl} + {@code DirectEmbedder}，
 * 不是测试夹具里的 stub。
 *
 * <p>🔴 <b>为什么端口是固定的</b>：mock 与被测应用是同一个进程，
 * {@code minicoze.model-service.base-url} 必须在上下文启动时就指向 mock 的端口；
 * 而随机端口要到 Web 服务器 {@code start()} 之后才确定。
 * 「{@code @BeforeEach} 里捕获端口再给属性用」的做法在本仓库<b>不成立</b>：
 * {@code @Value("${minicoze.model-service.base-url}")} 在 refresh 的
 * {@code finishBeanFactoryInitialization}（单例实例化）阶段就解析完了，
 * 早于端口分配，也早于任何 {@code @BeforeEach}；等得到 {@code @BeforeEach} 时
 * 属性早已定型。
 * 所以这里在类加载时占一个空闲端口，用 {@code @DynamicPropertySource} 同时固定
 * {@code server.port} 与 {@code minicoze.model-service.base-url}（两者指向同一端口）。
 *
 * <p>🔴 <b>为什么 {@code @DynamicPropertySource} 能覆盖 RANDOM_PORT 的 server.port=0</b>：
 * RANDOM_PORT 的 {@code server.port=0} 由 Spring Boot 写进「内联属性」源
 * （{@code SpringBootTestContextBootstrapper}，在 {@code prepareEnvironment} 阶段）；
 * 而 {@code @DynamicPropertySource} 走 {@code DynamicPropertiesContextCustomizer}，
 * 作为 {@code ApplicationContextInitializer} 在随后的 {@code applyInitializers} 阶段
 * 用 {@code sources.addFirst(...)} 挂到最前面 → 优先级高于内联属性源。
 * 因此实际监听端口 = 固定端口，{@code @LocalServerPort} 与 base-url 指向同一个端口。
 *
 * <p>🔴 <b>本用例需要 Docker</b>：{@link RagInfraTestBase} 用 Testcontainers 起真实
 * pgvector（{@code pgvector/pgvector:pg16}）跑 Flyway 迁移。本机 Docker 未启动，
 * <b>该用例在本环境无法执行</b>（只能编译通过），属于环境限制而非用例缺陷。
 */
@DisplayName("模型管理 mock 端到端验收")
class MockModelServiceAcceptanceTest extends RagInfraTestBase {

    /** mock 目录里的 4 条（见 MockModelCatalog） */
    private static final String MODEL_ACTIVE_1024 = "1900000000000000001";
    private static final String MODEL_DISABLED = "1900000000000000002";
    private static final String MODEL_ACTIVE_1536 = "1900000000000000003";
    private static final String MODEL_CHAT = "1900000000000000004";

    /** 检索用的文本：关键词全部落在 mock 的「退货售后」主题上，与 query 同主题 */
    private static final String POLICY_TEXT = """
            本店支持无理由退货。退货申请需在签收后七日内提交，退款原路返回；
            换货需商品完好，售后流程与政策以页面公示为准。""";

    private static final String QUERY = "退货政策";

    /** 固定端口：mock 与被测应用同进程，base-url 必须在上下文启动前就确定 */
    private static final int MOCK_PORT = freePort();

    @DynamicPropertySource
    static void mockProperties(DynamicPropertyRegistry registry) {
        registry.add("server.port", () -> String.valueOf(MOCK_PORT));
        registry.add("minicoze.mock.model-service.enabled", () -> "true");
        registry.add("minicoze.model-service.base-url",
                () -> "http://localhost:" + MOCK_PORT + "/api/mock-model-service");
    }

    @Test
    @DisplayName("建库→登记文档→READY→有向量→检索命中（mock 向量过默认阈值 0.7）")
    void mockDrivesTheWholeRagPipeline() {
        // 0) 先确认 mock 真的开着且在本进程内提供目录（5 条）
        Resp mockList = get("/mock-model-service/models");
        assertThat(mockList.code()).as("mock list: %s", mockList.body()).isZero();
        assertThat(mockList.data().path("list").size()).isEqualTo(5);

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
    @DisplayName("建库校验对齐 mock 的 4 条：停用 44007 / chat 40000 / 1536 维可建库")
    void createKbValidationAgainstMockCatalog() {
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
