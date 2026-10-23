package com.minicoze.server.mock;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * 模型管理 mock 的固定目录（4 条，不写库、不返回任何 Key）。
 *
 * <p>这 4 条刻意覆盖 RAG 建库校验的四种归类：
 * <ul>
 *   <li>{@code ...001} active + embedding + dim=1024 → 可建库</li>
 *   <li>{@code ...002} disabled → 44007（模型状态不满足操作）</li>
 *   <li>{@code ...003} dim=1536 → 40000（一期锁定 1024 维，维度不符）</li>
 *   <li>{@code ...004} chat 类型 → 40000（非 embedding 模型）</li>
 * </ul>
 *
 * <p>🔴 <b>出参不含任何 Key 字段</b>（apiKey / api_key_cipher / api_key_iv）：
 * RAG 侧零接触凭据是硬约束，mock 也不许把凭据带出来。
 *
 * <p>🔴 <b>id 一律用字符串</b>：雪花 ID 超出 JS 的安全整数范围，接口层统一按字符串传。
 */
public final class MockModelCatalog {

    /** mock 模型条目；字段与 review/13 §3.2 的列表出参一一对应（无凭据字段） */
    public record MockModel(String id,
                             String name,
                             String modelName,
                             String providerCode,
                             int embeddingDim,
                             String status,
                             String modelType) {
    }

    public static final String ID_ACTIVE_1024 = "1900000000000000001";
    public static final String ID_DISABLED = "1900000000000000002";
    public static final String ID_ACTIVE_1536 = "1900000000000000003";
    public static final String ID_CHAT = "1900000000000000004";

    private static final List<MockModel> MODELS = List.of(
            new MockModel(ID_ACTIVE_1024, "Mock 通义千问 text-embedding-v4", "text-embedding-v4",
                    "mock", 1024, "active", "embedding"),
            new MockModel(ID_DISABLED, "Mock 停用嵌入模型", "text-embedding-v4-off",
                    "mock", 1024, "disabled", "embedding"),
            new MockModel(ID_ACTIVE_1536, "Mock 1536 维嵌入模型", "text-embedding-v3",
                    "mock", 1536, "active", "embedding"),
            new MockModel(ID_CHAT, "Mock 对话模型", "qwen-plus",
                    "mock", 1024, "active", "chat"));

    private MockModelCatalog() {
    }

    /**
     * 按类型过滤的列表。
     *
     * @param type 类型过滤（null / 空白 = 不过滤，如 {@code embedding} / {@code chat}）
     */
    public static List<MockModel> list(String type) {
        if (type == null || type.isBlank()) {
            return MODELS;
        }
        String normalized = type.trim().toLowerCase(Locale.ROOT);
        return MODELS.stream()
                .filter(m -> normalized.equals(m.modelType().toLowerCase(Locale.ROOT)))
                .toList();
    }

    /** 按 id 精确查找 */
    public static Optional<MockModel> find(String id) {
        if (id == null || id.isBlank()) {
            return Optional.empty();
        }
        String trimmed = id.trim();
        return MODELS.stream().filter(m -> m.id().equals(trimmed)).findFirst();
    }
}
