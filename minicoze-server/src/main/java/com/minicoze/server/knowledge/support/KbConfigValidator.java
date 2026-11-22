package com.minicoze.server.knowledge.support;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.knowledge.service.impl.EmbeddingDims;
import java.net.URI;
import java.util.Objects;
import java.util.Set;

/**
 * 知识库建库/改库的共用入参校验：库级检索参数 + 图标。
 *
 * <p>库级检索参数可空（null = 继承全局默认）；图标必须有值（缺省用默认 emoji）。
 */
public final class KbConfigValidator {

    /** 库级 topK 合法区间，与检索侧 checkTopK 保持一致 */
    public static final int TOP_K_MIN = 1;
    public static final int TOP_K_MAX = 20;

    /** 库级阈值合法区间，与检索侧 checkMinScore 保持一致 */
    public static final double MIN_SCORE_MIN = 0.0D;
    public static final double MIN_SCORE_MAX = 1.0D;

    /** 库级单文档命中上限合法区间（0 = 该库不限额，与现状一致） */
    public static final int MAX_HITS_PER_DOCUMENT_MIN = 0;
    public static final int MAX_HITS_PER_DOCUMENT_MAX = 50;

    /** 图标类型白名单 */
    public static final Set<String> ICON_TYPES = Set.of("emoji", "image");

    /** 默认图标：建库时没指定就用它 */
    public static final String DEFAULT_ICON_TYPE = "emoji";
    public static final String DEFAULT_ICON_VALUE = "📘";

    private KbConfigValidator() {
    }

    /**
     * 校验库级 topK。null 直接放过（= 继承全局）。
     *
     * @throws BusinessException 越界时 40000
     */
    public static Integer checkDefaultTopK(Integer topK) {
        if (topK == null) {
            return null;
        }
        if (topK < TOP_K_MIN || topK > TOP_K_MAX) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "库级召回条数必须在 " + TOP_K_MIN + ".." + TOP_K_MAX + " 之间，当前值 " + topK);
        }
        return topK;
    }

    /**
     * 校验库级阈值。null 直接放过（= 继承全局）。
     *
     * @throws BusinessException 越界时 40000
     */
    public static Double checkDefaultScoreThreshold(Double threshold) {
        if (threshold == null) {
            return null;
        }
        if (Double.isNaN(threshold) || threshold < MIN_SCORE_MIN || threshold > MIN_SCORE_MAX) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "库级分数阈值必须在 " + MIN_SCORE_MIN + ".." + MIN_SCORE_MAX + " 之间，当前值 " + threshold);
        }
        return threshold;
    }

    /**
     * 校验库级单文档命中上限。null 直接放过（= 继承全局默认）。
     * 0 = 该库显式关闭限额；越界 40000。
     */
    public static Integer checkMaxHitsPerDocument(Integer value) {
        if (value == null) {
            return null;
        }
        if (value < MAX_HITS_PER_DOCUMENT_MIN || value > MAX_HITS_PER_DOCUMENT_MAX) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "单文档命中上限必须在 " + MAX_HITS_PER_DOCUMENT_MIN
                            + ".." + MAX_HITS_PER_DOCUMENT_MAX + " 之间，当前值 " + value);
        }
        return value;
    }

    /**
     * 校验并归一化图标。type/value 任一为空则用默认 emoji。
     *
     * <p>image 类型只接受 http/https URL —— 不存 base64，避免列表接口被撑爆。
     *
     * @throws BusinessException 类型非法或 URL 非法时 40000
     */
    public static Icon checkIcon(String iconType, String iconValue) {
        String type = iconType == null || iconType.isBlank() ? DEFAULT_ICON_TYPE : iconType.trim().toLowerCase();
        String value = iconValue == null || iconValue.isBlank() ? DEFAULT_ICON_VALUE : iconValue.trim();
        if (!ICON_TYPES.contains(type)) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "图标类型非法：" + type + "（只支持 emoji / image）");
        }
        if (value.length() > 512) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "图标值最长 512 字符");
        }
        if ("image".equals(type)) {
            if (!isHttpUrl(value)) {
                throw new BusinessException(ErrorCode.PARAM_INVALID, "图片图标必须是 http/https URL");
            }
        } else if (value.codePointCount(0, value.length()) > 4) {
            // emoji 最多允许 1 个字位（含 ZWJ 组合），超了多半是误传长文本
            throw new BusinessException(ErrorCode.PARAM_INVALID, "emoji 图标只支持单个 emoji");
        }
        return new Icon(type, value);
    }

    private static boolean isHttpUrl(String value) {
        try {
            URI uri = URI.create(value);
            String scheme = uri.getScheme();
            return ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme))
                    && uri.getHost() != null;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /** 归一化后的图标。 */
    public record Icon(String type, String value) {
    }

    /**
     * 校验建库时选定的向量维度。
     *
     * <p>规则：选中维度必须在「该模型支持的档位集合」里，且必须已建 ANN 索引。
     * <ul>
     *   <li>模型没配 {@code embedding_dims} → 只支持 {@code modelDim} 这一档；</li>
     *   <li>选了但不在档位里 → 40000，提示可用档位是什么；</li>
     *   <li>档位在集合里但没建索引 → 40000，提示该维度只能用顺序扫描。</li>
     * </ul>
     *
     * <p>为什么必须校验而不是放任：向量维度与 HNSW 索引表达式绑定
     * （{@code embedding::vector(N)}），建了库却没对应索引的维度，检索会退化成
     * 顺序扫描 —— 库一大就拖垮整个服务。
     *
     * <p>⚠️ 模型默认维度（{@code modelDim}）不受索引白名单约束：它是模型自身
     * 决定的，本来就能建库（存量库里已经有这种库）。白名单只约束「用户主动换档位」。
     *
     * @param requested 用户选的维度；null = 用模型默认维度
     * @param modelDim  模型配置的默认维度
     * @param dimsCsv   模型支持的档位（CSV）；空 = 仅支持 modelDim
     * @return 实际使用的维度
     * @throws BusinessException 不在支持档位时 40000
     */
    public static int checkEmbeddingDim(Integer requested, Integer modelDim, String dimsCsv) {
        java.util.List<Integer> supported = parseSupportedDims(modelDim, dimsCsv);
        if (requested == null) {
            // 未指定 → 用模型默认维度（它必然在支持集合里）
            return modelDim;
        }
        if (!supported.contains(requested)) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "向量维度 " + requested + " 不被该模型支持，可用维度：" + supported);
        }
        if (!Objects.equals(requested, modelDim)
                && !EmbeddingDims.hasAnnIndex(requested)) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "向量维度 " + requested + " 尚未建立检索索引，只能使用顺序扫描；"
                            + "当前可用维度：" + EmbeddingDims.INDEXED_DIMS);
        }
        return requested;
    }

    /**
     * 解析模型支持的维度档位。
     *
     * <p>{@code dimsCsv} 为空 → 只返回 {@code modelDim}；否则解析 CSV 并与
     * {@code modelDim} 合并（模型默认维度永远可用）。
     */
    public static java.util.List<Integer> parseSupportedDims(Integer modelDim, String dimsCsv) {
        java.util.TreeSet<Integer> dims = new java.util.TreeSet<>();
        if (modelDim != null && modelDim > 0) {
            dims.add(modelDim);
        }
        if (dimsCsv != null && !dimsCsv.isBlank()) {
            for (String part : dimsCsv.split(",")) {
                String token = part.trim();
                if (token.isEmpty()) {
                    continue;
                }
                try {
                    int value = Integer.parseInt(token);
                    if (value > 0) {
                        dims.add(value);
                    }
                } catch (NumberFormatException ignored) {
                    // 脏数据忽略：单个坏档位不应让整个模型不可用
                }
            }
        }
        return java.util.List.copyOf(dims);
    }
}
