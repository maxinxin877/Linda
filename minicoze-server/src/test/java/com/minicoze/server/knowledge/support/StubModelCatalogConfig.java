package com.minicoze.server.knowledge.support;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.knowledge.service.EmbeddingCredentialProvider;
import com.minicoze.server.knowledge.service.ModelCatalogClient;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * Deterministic in-process stand-ins for acceptance tests.
 *
 * <p>Two upstreams are faked, mirroring the production split:
 * <ul>
 *   <li>model management — {@link ModelCatalogClient} stub (metadata only);</li>
 *   <li>model provider — {@link FakeEmbeddingProviderServer} behind a stub
 *       {@link EmbeddingCredentialProvider} (the credential hand-off RAG uses).</li>
 * </ul>
 *
 * <p>The real HTTP clients are exercised separately in EmbeddingDirectCallAcceptanceTest;
 * every other stage test uses these stubs so ingest/retrieval run offline and deterministically.
 *
 * <p>Vectors are keyword bags: dim 0 is a small base value (avoids zero vectors /
 * NaN cosine distance in pgvector), dims 1..n fire when the text contains a keyword.
 * Query "return policy" then has cosine ~1 with chunks containing those words and
 * ~0.03 score with everything else, which makes minScore=0.7 filtering predictable.
 *
 * <p>The vector dimension follows the referenced model (9001 → 1024, 9003 → 1536,
 * 9005 → 4096), so a non-1024 knowledge base indexes and retrieves end to end.
 */
@TestConfiguration
public class StubModelCatalogConfig {

    public static final String ACTIVE_1024 = "9001";
    public static final String DISABLED_1024 = "9002";
    public static final String ACTIVE_1536 = "9003";
    public static final String CHAT_MODEL = "9004";
    public static final String UNKNOWN_MODEL = "9999";
    /** 维度超过上限（2000）的模型：建库必须被拒 */
    public static final String ACTIVE_4096 = "9005";

    public static final String TRIGGER_DIM_MISMATCH = "TRIGGER_DIM_MISMATCH";
    public static final String TRIGGER_EMBED_FAIL = "EMBED_FAIL";

    private static final List<String> KEYWORDS = List.of("return", "refund", "policy");

    /** stub 的假 Key：只在本进程内流转 */
    private static final String STUB_API_KEY = "stub-key";

    /** 模型 id → 模型名（凭据下发时用） */
    private static final Map<String, String> MODEL_NAMES = Map.of(
            ACTIVE_1024, "stub-embed-1024",
            ACTIVE_1536, "stub-embed-1536",
            ACTIVE_4096, "stub-embed-4096");

    /** 模型名 → 维度（服务商按模型名出向量） */
    private static final Map<String, Integer> MODEL_DIMS = Map.of(
            "stub-embed-1024", 1024,
            "stub-embed-1536", 1536,
            "stub-embed-4096", 4096);

    /** 进程内唯一的服务商替身（测试类之间共享，故不随上下文重建） */
    private static final FakeEmbeddingProviderServer PROVIDER = new FakeEmbeddingProviderServer(
            StubModelCatalogConfig::vectorOf,
            FakeEmbeddingProviderServer.dimOf(MODEL_DIMS));

    static {
        PROVIDER.failMarker(TRIGGER_EMBED_FAIL);
        PROVIDER.wrongDimMarker(TRIGGER_DIM_MISMATCH);
        // 替身必须复刻真实服务商的「单批最多 10 条」约束（DashScope 百炼）。
        // 不设这条闸门，「整篇文档超过 10 个切片就向量化失败」这类缺陷在测试里根本不会发生 ——
        // 替身照单全收，缺陷被藏起来，用例永远绿。
        PROVIDER.maxInputCount(10);
    }

    /** 历次请求的 input 条数：断言客户端确实按服务商上限拆了批 */
    public static List<Integer> observedBatchSizes() {
        return PROVIDER.observedBatchSizes();
    }

    /** 清掉批次记录（用例之间隔离） */
    public static void clearObservedBatchSizes() {
        PROVIDER.clearObservedBatchSizes();
    }

    @Bean
    @Primary
    public ModelCatalogClient stubModelCatalogClient() {
        return new StubCatalogClient();
    }

    /** 凭据下发通道：RAG 传 modelConfigId，这里回 (apiKey, baseUrl, modelName) */
    @Bean
    @Primary
    public EmbeddingCredentialProvider stubEmbeddingCredentialProvider() {
        return modelConfigId -> {
            if (modelConfigId == null) {
                throw new BusinessException(ErrorCode.PARAM_INVALID, "modelConfigId is required");
            }
            String modelName = MODEL_NAMES.get(String.valueOf(modelConfigId));
            if (modelName == null) {
                // 与 requireEmbeddingModel 保持同一套归类
                new StubCatalogClient().requireEmbeddingModel(modelConfigId, null);
                throw new BusinessException(ErrorCode.MODEL_CONFIG_NOT_FOUND, "embedding model not found");
            }
            return new EmbeddingCredentialProvider.EmbeddingCredential(
                    STUB_API_KEY, PROVIDER.baseUrl(), modelName);
        };
    }

    /** Same deterministic mapping is reused by query and chunk vectors. */
    public static float[] vectorOf(String text, int dim) {
        float[] vector = new float[dim];
        String lower = text == null ? "" : text.toLowerCase(Locale.ROOT);
        for (int i = 0; i < KEYWORDS.size(); i++) {
            if (lower.contains(KEYWORDS.get(i))) {
                vector[i] = 1.0f;
            }
        }
        // Deterministic low-amplitude noise: keeps the vector non-zero (no NaN cosine in
        // pgvector) while two texts without keywords stay ~orthogonal, so an unrelated
        // query really scores ~0 instead of matching every keyword-free chunk.
        long seed = fnv1a(lower);
        for (int i = 0; i < vector.length; i++) {
            seed = seed * 6364136223846793005L + 1442695040888963407L;
            vector[i] += ((seed >>> 40) / 16777215.0f - 0.5f) * 0.01f;
        }
        return vector;
    }

    private static long fnv1a(String value) {
        long hash = 0xcbf29ce484222325L;
        for (int i = 0; i < value.length(); i++) {
            hash ^= value.charAt(i);
            hash *= 0x100000001b3L;
        }
        return hash;
    }

    static final class StubCatalogClient implements ModelCatalogClient {

        private static final EmbeddingModel ACTIVE = new EmbeddingModel(
                9001L, "stub-1024", "stub-embed-1024", "stub", 1024, "active", "embedding", null);
        private static final EmbeddingModel ACTIVE_1536_MODEL = new EmbeddingModel(
                9003L, "stub-1536", "stub-embed-1536", "stub", 1536, "active", "embedding", null);
        private static final EmbeddingModel ACTIVE_4096_MODEL = new EmbeddingModel(
                9005L, "stub-4096", "stub-embed-4096", "stub", 4096, "active", "embedding", null);

        @Override
        public List<EmbeddingModel> listEmbeddingModels() {
            return List.of(ACTIVE);
        }

        @Override
        public List<EmbeddingModel> listEmbeddingModelsFresh() {
            return listEmbeddingModels();
        }

        @Override
        public EmbeddingModel requireEmbeddingModel(Long modelConfigId, Long viewerId) {
            if (modelConfigId == null) {
                throw new BusinessException(ErrorCode.PARAM_INVALID, "embeddingModelId is required");
            }
            return switch (String.valueOf(modelConfigId)) {
                case ACTIVE_1024 -> ACTIVE;
                case DISABLED_1024 -> throw new BusinessException(
                        ErrorCode.MODEL_STATUS_ILLEGAL, "embedding model is disabled");
                case ACTIVE_1536 -> ACTIVE_1536_MODEL;
                case ACTIVE_4096 -> ACTIVE_4096_MODEL;
                case CHAT_MODEL -> throw new BusinessException(
                        ErrorCode.PARAM_INVALID, "referenced model is not an embedding model");
                default -> throw new BusinessException(
                        ErrorCode.MODEL_CONFIG_NOT_FOUND, "embedding model not found");
            };
        }
    }
}
