package com.minicoze.server.knowledge.support;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.model.BusinessException;
import com.minicoze.server.knowledge.service.ModelCatalogClient;
import com.minicoze.server.knowledge.vo.EmbeddingProbeVO;
import java.util.List;
import java.util.Locale;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * Deterministic in-process ModelCatalogClient for acceptance tests.
 *
 * <p>The real HTTP client is exercised separately in EmbeddingDelegateAcceptanceTest;
 * every other stage test uses this stub so ingest/retrieval run offline and deterministically.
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

    @Bean
    @Primary
    public ModelCatalogClient stubModelCatalogClient() {
        return new StubCatalogClient();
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
                9001L, "stub-1024", "stub-embed-1024", "stub", 1024, "active", "embedding");
        private static final EmbeddingModel ACTIVE_1536_MODEL = new EmbeddingModel(
                9003L, "stub-1536", "stub-embed-1536", "stub", 1536, "active", "embedding");
        private static final EmbeddingModel ACTIVE_4096_MODEL = new EmbeddingModel(
                9005L, "stub-4096", "stub-embed-4096", "stub", 4096, "active", "embedding");

        @Override
        public List<EmbeddingModel> listEmbeddingModels() {
            return List.of(ACTIVE);
        }

        @Override
        public EmbeddingModel requireEmbeddingModel(Long modelConfigId) {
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

        @Override
        public EmbedResult embed(Long modelConfigId, List<String> inputs) {
            for (String input : inputs) {
                if (input != null && input.contains(TRIGGER_DIM_MISMATCH)) {
                    throw new BusinessException(ErrorCode.VECTOR_DIM_MISMATCH,
                            "embedding dim mismatch: expect 1024 got 1536");
                }
                if (input != null && input.contains(TRIGGER_EMBED_FAIL)) {
                    throw new BusinessException(ErrorCode.UPSTREAM_ERROR,
                            "stub upstream failure");
                }
            }
            // 维度按被调模型走：不同维度的模型各出各的向量空间
            int dim = dimOf(modelConfigId);
            return new EmbedResult(
                    inputs.stream().map(input -> vectorOf(input, dim)).toList(),
                    dim, "stub-embed-" + dim);
        }

        /** 模型 id → 维度；未知模型按 1024 处理 */
        private int dimOf(Long modelConfigId) {
            if (modelConfigId == null) {
                return 1024;
            }
            return switch (String.valueOf(modelConfigId)) {
                case ACTIVE_1536 -> 1536;
                case ACTIVE_4096 -> 4096;
                default -> 1024;
            };
        }

        @Override
        public EmbeddingProbeVO probe() {
            return new EmbeddingProbeVO(true, true, 1);
        }
    }
}