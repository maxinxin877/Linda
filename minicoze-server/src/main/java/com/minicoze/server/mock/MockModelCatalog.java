package com.minicoze.server.mock;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * 模型管理 mock 的固定目录（5 条，不写库、不返回任何 Key）。
 *
 * <p>这 5 条刻意覆盖 RAG 建库校验与委托调用的全部归类：
 * <ul>
 *   <li>{@code ...001} active + embedding + dim=1024 → 可建库</li>
 *   <li>{@code ...002} disabled → 44007（模型状态不满足操作）</li>
 *   <li>{@code ...003} dim=1536 → 可建库（维度已放开为 1..2000，建库时按模型维度冻结）</li>
 *   <li>{@code ...004} chat 类型 → 40000（非 embedding 模型）</li>
 *   <li>{@code ...005} 服务商与模型同时停用 → 40400（服务商不可用，优先于 44007）</li>
 * </ul>
 *
 * <p>🔴 <b>出参不含任何 Key 字段</b>（apiKey / api_key_cipher / api_key_iv）：
 * RAG 侧零接触凭据是硬约束，mock 也不许把凭据带出来。
 *
 * <p>🔴 <b>id 一律用字符串</b>：雪花 ID 超出 JS 的安全整数范围，接口层统一按字符串传。
 */
public final class MockModelCatalog {

    /** mock 模型条目；字段与正式列表接口的出参一一对应（无凭据字段） */
    public record MockModel(String id,
                             String name,
                             String modelName,
                             String providerCode,
                             int embeddingDim,
                             String status,
                             String modelType,
                             String providerStatus) {
    }

    public static final String ID_ACTIVE_1024 = "1900000000000000001";
    public static final String ID_DISABLED = "1900000000000000002";
    public static final String ID_ACTIVE_1536 = "1900000000000000003";
    public static final String ID_CHAT = "1900000000000000004";
    public static final String ID_PROVIDER_DISABLED = "1900000000000000005";

    private static final List<MockModel> MODELS = List.of(
            new MockModel(ID_ACTIVE_1024, "Mock 通义千问 text-embedding-v4", "text-embedding-v4",
                    "mock", 1024, "active", "embedding", "active"),
            new MockModel(ID_DISABLED, "Mock 停用嵌入模型", "text-embedding-v4-off",
                    "mock", 1024, "disabled", "embedding", "active"),
            new MockModel(ID_ACTIVE_1536, "Mock 1536 维嵌入模型", "text-embedding-v3",
                    "mock", 1536, "active", "embedding", "active"),
            new MockModel(ID_CHAT, "Mock 对话模型", "qwen-plus",
                    "mock", 1024, "active", "chat", "active"),
            new MockModel(ID_PROVIDER_DISABLED, "Mock 服务商停用模型", "text-embedding-v4-offline",
                    "mock", 1024, "disabled", "embedding", "disabled"));

    private MockModelCatalog() {
    }

    /**
     * 按类型与可用性过滤的列表（对应正式接口的 {@code modelType} / {@code onlyAvailable} 参数）。
     *
     * @param modelType      类型过滤（null / 空白 = 不过滤，如 {@code embedding} / {@code chat}）
     * @param onlyAvailable  true = 只返回「模型 active 且服务商 active」的行
     */
    public static List<MockModel> list(String modelType, boolean onlyAvailable) {
        return MODELS.stream()
                .filter(m -> matchesType(m, modelType))
                .filter(m -> !onlyAvailable || isAvailable(m))
                .toList();
    }

    private static boolean matchesType(MockModel model, String modelType) {
        if (modelType == null || modelType.isBlank()) {
            return true;
        }
        String normalized = modelType.trim().toLowerCase(Locale.ROOT);
        return normalized.equals(model.modelType().toLowerCase(Locale.ROOT));
    }

    /** 可用 = 模型 active 且服务商 active（服务商停用的模型建库校验时就不该放行） */
    private static boolean isAvailable(MockModel model) {
        return "active".equalsIgnoreCase(model.status())
                && "active".equalsIgnoreCase(model.providerStatus());
    }

    /** 按 id 精确查找 */
    public static Optional<MockModel> find(String id) {
        if (id == null || id.isBlank()) {
            return Optional.empty();
        }
        String trimmed = id.trim();
        return MODELS.stream().filter(m -> m.id().equals(trimmed)).findFirst();
    }

    /** 按模型名查找（服务商侧按 model 名路由，mock 用它反查维度） */
    public static Optional<MockModel> findByModelName(String modelName) {
        if (modelName == null || modelName.isBlank()) {
            return Optional.empty();
        }
        String trimmed = modelName.trim();
        return MODELS.stream().filter(m -> m.modelName().equals(trimmed)).findFirst();
    }
}
