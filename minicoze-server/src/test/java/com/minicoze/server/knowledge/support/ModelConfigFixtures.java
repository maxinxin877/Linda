package com.minicoze.server.knowledge.support;

import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 往真实 {@code model_config} / {@code model_provider} 表里塞模型行的夹具。
 *
 * <p>🔴 <b>为什么不再用假 HTTP 模型服务</b>：模型目录已改为进程内调用基础 D
 * （{@code ModelManagementCatalogProvider}），用例要命中目录就必须在真表里有行。
 * 这样测的正是生产路径：真表 → 基础 D 的 Service → RAG。
 *
 * <p>🔴 <b>Key 是占位密文</b>：本夹具不产真实密文（真实密文要 AES 主密钥与随机 IV），
 * 只保证 {@code NOT NULL} 约束满足。用例若要走真实凭据下发（解密），
 * 改用 {@code ApiKeyCryptoService#encrypt} 落密文，见 EmbeddingCredentialAcceptanceTest。
 */
public final class ModelConfigFixtures {

    /** 占位密文/IV/前缀：仅满足 NOT NULL，不参与任何加解密 */
    private static final String PLACEHOLDER_CIPHER = "placeholder-cipher";
    private static final String PLACEHOLDER_IV = "placeholder-iv";
    private static final String PLACEHOLDER_PREFIX = "sk-x****";

    private ModelConfigFixtures() {
    }

    /**
     * 插入（或更新）一个模型服务商。
     *
     * @param status active / disabled —— 停用的服务商会让其下模型从「可用目录」里消失
     */
    public static void seedProvider(JdbcTemplate jdbc, String code, String name,
                                     String baseUrl, String status) {
        jdbc.update("""
                        INSERT INTO model_provider
                            (id, code, name, protocol, base_url, is_builtin, created_by, status)
                        VALUES (?, ?, ?, 'openai', ?, FALSE, 0, ?)
                        ON CONFLICT (code) DO UPDATE
                           SET name = EXCLUDED.name,
                               base_url = EXCLUDED.base_url,
                               status = EXCLUDED.status
                        """,
                providerId(code), code, name, baseUrl, status);
    }

    /**
     * 插入（或更新）一条模型配置。
     *
     * <p>{@code created_at} 固定成同一个值：目录列表按 {@code created_at DESC, id DESC} 排序，
     * 固定时间戳才能让「哪条排在第几页」可预期（翻页用例要靠这个）。
     *
     * @param modelType embedding / chat
     * @param dim       仅 embedding 有值；chat 传 null（表上有 CHECK 约束）
     */
    public static void seedModel(JdbcTemplate jdbc, long id, String providerCode, String name,
                                 String modelName, String modelType, Integer dim, String status) {
        jdbc.update("""
                        INSERT INTO model_config
                            (id, provider_code, name, model_name, model_type, embedding_dim,
                             api_key_cipher, api_key_iv, api_key_prefix, status, created_by,
                             created_at, updated_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0,
                                TIMESTAMP '2026-01-01 00:00:00', TIMESTAMP '2026-01-01 00:00:00')
                        ON CONFLICT (id) DO UPDATE
                           SET provider_code = EXCLUDED.provider_code,
                               name = EXCLUDED.name,
                               model_name = EXCLUDED.model_name,
                               model_type = EXCLUDED.model_type,
                               embedding_dim = EXCLUDED.embedding_dim,
                               status = EXCLUDED.status
                        """,
                id, providerCode, name, modelName, modelType, dim,
                PLACEHOLDER_CIPHER, PLACEHOLDER_IV, PLACEHOLDER_PREFIX, status);
    }

    /** 由服务商编码派生一个稳定的 id（避免与真实雪花 id 撞车） */
    private static long providerId(String code) {
        return 1800000000000000000L + Math.abs(code.hashCode());
    }
}
