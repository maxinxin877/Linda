package com.minicoze.server.knowledge.support;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;

import com.minicoze.server.security.JwtTokenProvider;

/**
 * Base for RAG acceptance tests: real Spring context, real Flyway migrations,
 * real pgvector database, real HTTP filters (trace id + JWT + internal auth).
 *
 * <p>Only the model-management service is faked (see StubModelCatalogConfig).
 *
 * <p>鉴权默认开启：每个请求自动带一个真实 JWT（{@link #TEST_USER_ID}），
 * 因为写操作会走 {@code CurrentUserHolder.requireUserId()} 拿 userId。
 *
 * <p>HTTP is issued through the JDK client on purpose: HttpURLConnection (used by
 * RestTemplate) turns a 401 response into a retry error and hides the response body,
 * and the internal-auth contract is precisely about that 401 body.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestPropertySource(properties = {
        "minicoze.security.enabled=true",
        "minicoze.app-env=test",
        "minicoze.internal.token=test-internal-token-0123456789abcdef",
        // 基础 D 合入后：API Key 加密主密钥必配，否则 ApiKeyCryptoServiceImpl 构造器抛异常、应用起不来
        // Base64("0123456789abcdef0123456789abcdef") —— 测试专用，非任何环境真实密钥
        "minicoze.model.api-key.aes-key=MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=",
        "minicoze.embedding.allow-env-fallback=false",
        // 🔑 测试环境必须关掉 mock 模型服务商。
        // 原因：主 application.yml 通过 spring.config.import 导入本机 .env.local，
        // 那里通常开着 MOCK_MODEL_SERVICE_ENABLED=true，会连带把
        // ModelManagementCredentialProvider（条件 havingValue="false"）从容器里拿掉，
        // 导致本该验收真实凭据通道的测试直接报「找不到 bean」。
        // @TestPropertySource 优先级高于 config import，能稳定覆盖本机环境文件的值。
        // 需要 mock 的用例（如 MockModelServiceAcceptanceTest）用 @DynamicPropertySource 单独开。
        "minicoze.mock.model-service.enabled=false",
        "minicoze.knowledge.embed-batch-size=2",
        // 测试用 file server 跑在 127.0.0.1：SSRF 加固默认拦私网，测试里显式放行
        "minicoze.knowledge.file-fetch.allow-private-addresses=true",
        "springdoc.api-docs.enabled=false",
        "knife4j.enable=false"
})
public abstract class RagInfraTestBase {

    /** 验收测试统一使用的用户 id，created_by 等落库字段都取自它 */
    protected static final Long TEST_USER_ID = 9001L;

    /**
     * 签发令牌时携带的版本号（{@code tv} 声明）。JwtAuthenticationFilter 会逐请求
     * 与库里 {@code user.token_version} 比对，不一致即判失效，所以这里必须取自真实用户行。
     */
    protected static final long TEST_TOKEN_VERSION = 0L;

    protected static final PostgreSQLContainer<?> POSTGRES =
            new PostgreSQLContainer<>("pgvector/pgvector:pg16")
                    .withDatabaseName("minicoze_test")
                    .withUsername("minicoze")
                    .withPassword("minicoze");

    /** 测试自造绑定行用的 id 序列（绑定表归核心 A，RAG 侧只能自己造数据） */
    private static final java.util.concurrent.atomic.AtomicLong BINDING_ID_SEQ =
            new java.util.concurrent.atomic.AtomicLong(8000000000000000001L);

    static {
        POSTGRES.start();
    }

    @DynamicPropertySource
    static void datasourceProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.flyway.enabled", () -> "true");
    }

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    @Autowired
    protected JdbcTemplate jdbc;

    @Autowired
    protected ObjectMapper json;

    @Autowired
    protected JwtTokenProvider jwtTokenProvider;

    /**
     * 是否给每个请求自动带上 JWT。默认开：RAG 写操作需要真实用户身份
     * （CurrentUserHolder.requireUserId），关掉鉴权就无从谈起。
     * 需要测匿名请求的用例覆写为 false。
     */
    protected boolean autoAuth() {
        return true;
    }

    @LocalServerPort
    protected int port;

    @BeforeEach
    void cleanDatabase() {
        // agent / agent_version 也一起清：绑定类用例现在要真建 Agent（见 createAgent），
        // 不清理的话上一个用例的 Agent 会残留，用例之间互相干扰。
        // 必须带 CASCADE：agent_version / agent_config_snapshot 对 agent 有外键，
        // 裸 TRUNCATE 会报 "cannot truncate a table referenced in a foreign key constraint"。
        jdbc.execute("TRUNCATE TABLE knowledge_base, knowledge_document, knowledge_chunk, "
                + "chunk_vector, agent_kb_binding, retrieve_trace, "
                + "agent, agent_version, agent_config_snapshot CASCADE");
        // 模型目录现在来自真实基础 D（进程内调用），用例自己往 model_config 塞行；
        // 不清就会串到别的用例（容器是静态的，全类共享一个库）
        jdbc.execute("TRUNCATE TABLE model_config");
        // 🔑 鉴权整改（基础 A 二期）后，JwtAuthenticationFilter 会逐请求拿 JWT 的 tv 声明
        // 与库里 user.token_version 比对：库里没有对应用户行 → tokenVersionOf 返回 null →
        // 判定「令牌版本已失效」→ 40100，所有需要登录的用例在第一步就挂。
        // 所以这里必须先把测试用户行建出来（token_version 与 TEST_TOKEN_VERSION 对齐）。
        ensureTestUser(TEST_USER_ID, "rag-test-user");
    }

    /**
     * 补一条测试用 {@code user} 行。
     *
     * <p>为什么需要：鉴权整改后 JWT 不再是「签了就算」，而是逐请求比对库里的
     * {@code token_version}。查不到用户行时 {@code tokenVersionOf} 返回 null，
     * 比对必然失败 → 40100。用例里所有以用户身份发的请求都会在这一步被拦掉。
     *
     * @param userId 用户 id（{@link #TEST_USER_ID} 或归属类用例里的「另一个用户」）
     * @param username 登录名，需满足唯一约束
     */
    protected void ensureTestUser(long userId, String username) {
        jdbc.update("INSERT INTO \"user\" (id, username, email, token_version) "
                        + "VALUES (?, ?, ?, 0) "
                        + "ON CONFLICT (id) DO UPDATE SET token_version = 0",
                userId, username, username + "@test.local");
    }

    /** HTTP response wrapper: status + parsed body + headers. */
    protected record Resp(int status, JsonNode body, HttpHeaders headers) {

        public int code() {
            return body.path("code").asInt(-1);
        }

        public JsonNode data() {
            return body.path("data");
        }
    }

    protected Resp get(String path) {
        return exchange(HttpMethod.GET, path, null, null);
    }

    protected Resp get(String path, Map<String, String> headers) {
        return exchange(HttpMethod.GET, path, null, headers);
    }

    protected Resp post(String path, Object body) {
        return exchange(HttpMethod.POST, path, body, null);
    }

    protected Resp post(String path, Object body, Map<String, String> headers) {
        return exchange(HttpMethod.POST, path, body, headers);
    }

    protected Resp put(String path, Object body) {
        return exchange(HttpMethod.PUT, path, body, null);
    }

    protected Resp put(String path, Object body, Map<String, String> headers) {
        return exchange(HttpMethod.PUT, path, body, headers);
    }

    protected Resp delete(String path) {
        return exchange(HttpMethod.DELETE, path, null, null);
    }

    protected Resp delete(String path, Map<String, String> headers) {
        return exchange(HttpMethod.DELETE, path, null, headers);
    }

    /**
     * 以指定用户身份发请求的请求头（覆盖默认的 {@link #TEST_USER_ID} 身份）。
     *
     * <p>归属类用例需要「另一个用户」：默认身份是 9001，用例里用 {@code asUser(9002)}
     * 换一个真实 JWT（同样的签发逻辑，不是伪造身份）。
     */
    protected Map<String, String> asUser(long userId) {
        // 归属类用例要发「另一个用户」的请求：这个用户同样得在 user 表里有行，
        // 否则该请求会在 token_version 比对处被判失效（40100），测不到归属逻辑本身。
        ensureTestUser(userId, "rag-test-user-" + userId);
        return Map.of("Authorization",
                "Bearer " + jwtTokenProvider.createToken(userId, List.of("user"), TEST_TOKEN_VERSION));
    }

    protected Resp exchange(HttpMethod method, String path, Object body, Map<String, String> headers) {
        Map<String, String> effective = new LinkedHashMap<>();
        if (headers != null) {
            effective.putAll(headers);
        }
        effective.putIfAbsent("X-Trace-Id", newTraceId());
        if (autoAuth()) {
            effective.putIfAbsent("Authorization", "Bearer " + jwtTokenProvider
                    .createToken(TEST_USER_ID, List.of("user"), TEST_TOKEN_VERSION));
        }

        String payload = body == null ? null
                : (body instanceof String raw ? raw : writeJson(body));
        HttpRequest.BodyPublisher publisher = payload == null
                ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(payload);

        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + "/api" + path))
                .timeout(Duration.ofSeconds(30))
                .method(method.name(), publisher);
        effective.forEach(builder::header);
        if (payload != null) {
            builder.setHeader("Content-Type", "application/json");
        }

        try {
            HttpResponse<String> response = httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofString());
            HttpHeaders responseHeaders = new HttpHeaders();
            response.headers().map().forEach((key, values) -> responseHeaders.put(key, new ArrayList<>(values)));
            JsonNode parsed;
            String rawBody = response.body();
            if (rawBody == null || rawBody.isBlank()) {
                parsed = json.createObjectNode();
            } else {
                try {
                    parsed = json.readTree(rawBody);
                } catch (Exception e) {
                    parsed = json.createObjectNode().put("raw", rawBody);
                }
            }
            return new Resp(response.statusCode(), parsed, responseHeaders);
        } catch (Exception e) {
            throw new IllegalStateException("HTTP call failed: " + method + " " + path, e);
        }
    }

    protected String writeJson(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalStateException("failed to serialize request body", e);
        }
    }

    protected static String newTraceId() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    // ------------------------------------------------------------------
    // domain helpers
    // ------------------------------------------------------------------

    protected String createKb(String name) {
        return createKb(name, StubModelCatalogConfig.ACTIVE_1024);
    }

    protected String createKb(String name, String modelId) {
        Resp resp = post("/knowledge-bases", Map.of("name", name, "embeddingModelId", modelId));
        assertThat(resp.code()).as("create kb: %s", resp.body()).isZero();
        return resp.data().path("kbId").asText();
    }

    protected String registerDoc(String kbId, String fileName, String fileUrl) {
        Resp resp = post("/knowledge-bases/" + kbId + "/documents", Map.of(
                "fileId", "1900000000000000001",
                "fileName", fileName,
                "fileUrl", fileUrl));
        assertThat(resp.code()).as("register doc: %s", resp.body()).isZero();
        return resp.data().path("docId").asText();
    }

    protected String registerTextDoc(String kbId, String fileName, String content) {
        String url = TestFileServer.serve(fileName, TestFileServer.utf8(content));
        return registerDoc(kbId, fileName, url);
    }

    protected JsonNode indexStatus(String docId) {
        Resp resp = get("/documents/" + docId + "/index-status");
        assertThat(resp.code()).as("index-status: %s", resp.body()).isZero();
        return resp.data();
    }

    /** Polls the async index job until it reaches one of the expected terminal states. */
    protected JsonNode awaitDocStatus(String docId, String... expected) {
        List<String> targets = List.of(expected);
        Awaitility.await("index-status " + docId)
                .atMost(Duration.ofSeconds(60))
                .pollInterval(Duration.ofMillis(200))
                .until(() -> {
                    Resp resp = get("/documents/" + docId + "/index-status");
                    return resp.code() == 0 && targets.contains(resp.data().path("status").asText());
                });
        return indexStatus(docId);
    }

    /** Registers a txt document and waits until it is READY. */
    protected String createReadyTextDoc(String kbId, String content) {
        String docId = registerTextDoc(kbId, "policy-" + System.nanoTime() + ".txt", content);
        JsonNode status = awaitDocStatus(docId, "READY", "FAILED");
        assertThat(status.path("status").asText()).as("doc %s status: %s", docId, status).isEqualTo("READY");
        return docId;
    }

    protected long vectorCount(String docId) {
        Long count = jdbc.queryForObject(
                "SELECT count(*) FROM chunk_vector cv JOIN knowledge_chunk c ON c.id = cv.chunk_id "
                        + "WHERE c.document_id = ?",
                Long.class, Long.parseLong(docId));
        return count == null ? 0L : count;
    }

    /**
     * 建一个真实的 Agent 并返回它的 id。
     *
     * 为什么不能再用硬编码的假 agentId：
     * 绑定表的 HTTP 入口合并后统一到核心 A 的 AgentController，而它的
     * saveKnowledgeBindings 第一步就是 agentMapper.selectOwnedActive(userId, agentId)
     * ——假 id 查不到行，直接 40400，测试会在「绑定」这一步就挂，
     * 根本走不到后面要验的检索语义。
     *
     * 所以绑定类用例必须先真建 Agent。建完不要删（RAG 侧按 agent_id 读绑定，
     * 与 Agent 行本身无关），各用例用不同名字避免撞唯一约束。
     */
    protected long createAgent(String name) {
        Resp resp = post("/agents", Map.of("name", name));
        assertThat(resp.code()).as("create agent: %s", resp.body()).isZero();
        return Long.parseLong(resp.data().path("id").asText());
    }

    /**
     * 以指定身份建 Agent（归属越权用例需要「B 的 Agent」）。
     *
     * @param headers 通常是 asUser(long)；传 null 用默认身份
     */
    protected long createAgent(String name, Map<String, String> headers) {
        Resp resp = post("/agents", Map.of("name", name), headers);
        assertThat(resp.code()).as("create agent as other user: %s", resp.body()).isZero();
        return Long.parseLong(resp.data().path("id").asText());
    }

    protected long activeBindingRows(long agentId, long kbId) {
        Long count = jdbc.queryForObject(
                "SELECT count(*) FROM agent_kb_binding WHERE agent_id = ? AND knowledge_base_id = ? "
                        + "AND deleted_at IS NULL",
                Long.class, agentId, kbId);
        return count == null ? 0L : count;
    }

    /**
     * 直接写一行绑定（模拟核心 A 建好的绑定数据）。
     *
     * <p>绑定表归核心 A 所有，RAG 侧已无写入接口，测试只能自己造数据。
     */
    protected void insertBinding(long agentId, long kbId, Long createdBy) {
        ensureAgent(agentId, createdBy);
        jdbc.update("INSERT INTO agent_kb_binding "
                        + "(id, agent_id, knowledge_base_id, enabled, created_by, created_at, updated_at) "
                        + "VALUES (?, ?, ?, TRUE, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)",
                nextBindingId(), agentId, kbId, createdBy);
    }

    /**
     * 补一条 Agent 行（已存在则跳过）。
     *
     * <p>绑定表的 DDL 归核心 A，{@code agent_id} 带 {@code REFERENCES agent(id)} 外键；
     * RAG 侧的测试直接造绑定数据，agent 行没人建 —— 不先补这一行，插入就撞外键。
     */
    protected void ensureAgent(long agentId, Long createdBy) {
        jdbc.update("INSERT INTO agent (id, created_by, name) VALUES (?, ?, ?) ON CONFLICT (id) DO NOTHING",
                agentId, createdBy == null ? TEST_USER_ID : createdBy, "rag-test-agent");
    }

    /** 解绑（软删），同样只能测试自己造 */
    protected void softDeleteBinding(long agentId, long kbId) {
        jdbc.update("UPDATE agent_kb_binding SET deleted_at = CURRENT_TIMESTAMP "
                        + "WHERE agent_id = ? AND knowledge_base_id = ? AND deleted_at IS NULL",
                agentId, kbId);
    }

    private static long nextBindingId() {
        return BINDING_ID_SEQ.incrementAndGet();
    }
}