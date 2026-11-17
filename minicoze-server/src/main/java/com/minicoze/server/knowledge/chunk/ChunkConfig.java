package com.minicoze.server.knowledge.chunk;

import java.util.Map;

/**
 * 切片配置：策略 + 参数。
 *
 * 三档策略不是三份实现，而是同一套切片算法的三组参数：
 * - {@code default}：字符窗 500/50，历史行为，改参数会被拒；
 * - {@code markdown}：结构感知（标题链 + 原子块），固定 500/50；
 * - {@code custom}：全部可配，{@code boundary} 决定下刀位置。
 *
 * 记录里的四个字段都是**已解析**的最终值（不存 null）：
 * 库级默认、文档级覆盖、请求参数的合并在 {@link #resolve} 里完成，
 * 落库时写的就是实际生效的那一套。
 */
public record ChunkConfig(String strategy, int chunkSize, int overlap, ChunkBoundary boundary) {

    public static final String STRATEGY_DEFAULT = "default";
    public static final String STRATEGY_MARKDOWN = "markdown";
    public static final String STRATEGY_CUSTOM = "custom";

    public static final int DEFAULT_CHUNK_SIZE = 500;
    public static final int DEFAULT_OVERLAP = 50;

    /** 切片长度的合法区间 */
    public static final int MIN_CHUNK_SIZE = 100;
    public static final int MAX_CHUNK_SIZE = 4000;

    /** 构造即校验：非法组合不可能进入内存 */
    public ChunkConfig {
        if (strategy == null || strategy.isBlank()) {
            throw new IllegalArgumentException("切分策略不能为空");
        }
        if (chunkSize < MIN_CHUNK_SIZE || chunkSize > MAX_CHUNK_SIZE) {
            throw new IllegalArgumentException("chunkSize 必须在 " + MIN_CHUNK_SIZE + "~" + MAX_CHUNK_SIZE + " 之间");
        }
        if (overlap < 0 || overlap > chunkSize / 2) {
            throw new IllegalArgumentException("overlap 必须在 0~" + (chunkSize / 2) + " 之间");
        }
        if (boundary == null) {
            throw new IllegalArgumentException("切片边界不能为空");
        }
    }

    /** 全局默认：字符窗 500/50 */
    public static ChunkConfig defaults() {
        return new ChunkConfig(STRATEGY_DEFAULT, DEFAULT_CHUNK_SIZE, DEFAULT_OVERLAP, ChunkBoundary.CHAR);
    }

    /** 结构感知默认：500/50，句子边界 */
    public static ChunkConfig markdown() {
        return new ChunkConfig(STRATEGY_MARKDOWN, DEFAULT_CHUNK_SIZE, DEFAULT_OVERLAP, ChunkBoundary.SENTENCE);
    }

    /**
     * 解析请求里的配置（可空字段走档位默认），并按档位强制约束。
     *
     * 约束是刻意收紧的：{@code default} / {@code markdown} 两档的参数写死，
     * 传了别的值直接报错 —— 与一期 {@code checkChunkConfig} 的口径一致，
     * 免得「传了没生效」变成静默的假契约。
     *
     * @throws com.minicoze.server.common.exception.BusinessException 参数非法（40000）
     */
    public static ChunkConfig resolve(String strategy, Integer chunkSize, Integer overlap, String boundary) {
        String name = (strategy == null || strategy.isBlank())
                ? STRATEGY_DEFAULT : strategy.trim().toLowerCase(java.util.Locale.ROOT);
        switch (name) {
            case STRATEGY_DEFAULT -> {
                requireFixed(chunkSize, DEFAULT_CHUNK_SIZE, "chunkSize");
                requireFixed(overlap, DEFAULT_OVERLAP, "overlap");
                requireAbsent(boundary);
                return defaults();
            }
            case STRATEGY_MARKDOWN -> {
                requireFixed(chunkSize, DEFAULT_CHUNK_SIZE, "chunkSize");
                requireFixed(overlap, DEFAULT_OVERLAP, "overlap");
                requireAbsent(boundary);
                return markdown();
            }
            case STRATEGY_CUSTOM -> {
                int size = chunkSize == null ? DEFAULT_CHUNK_SIZE : chunkSize;
                int ov = overlap == null ? DEFAULT_OVERLAP : overlap;
                ChunkBoundary b = boundary == null || boundary.isBlank()
                        ? ChunkBoundary.SENTENCE : parseBoundary(boundary);
                try {
                    return new ChunkConfig(STRATEGY_CUSTOM, size, ov, b);
                } catch (IllegalArgumentException e) {
                    throw new com.minicoze.server.common.exception.BusinessException(
                            com.minicoze.server.common.ErrorCode.PARAM_INVALID, e.getMessage());
                }
            }
            default -> throw new com.minicoze.server.common.exception.BusinessException(
                    com.minicoze.server.common.ErrorCode.PARAM_INVALID, "不支持的切分策略：" + strategy);
        }
    }

    /**
     * 从数据库里的 JSONB 读回配置。
     *
     * 读库路径必须宽容：库里存的值都是写入时校验过的，但历史行可能缺字段。
     * 解析失败回退到默认档，不能让一行脏数据把整个索引任务带崩。
     *
     * 🔴 不能直接走 {@link #resolve}：resolve 是**请求**校验，
     * default / markdown 两档禁止显式传 boundary；而落库形态四个字段齐全，
     * markdown 档的快照里就带着 boundary=sentence。走 resolve 会被当成非法组合，
     * 静默回退到默认档 —— 后果是「快照写着 markdown，实际按 default 重新切」，
     * 且页面上显示的策略也是错的。
     */
    public static ChunkConfig fromMap(Map<String, Object> map) {
        if (map == null || map.isEmpty()) {
            return null;
        }
        try {
            String raw = text(map.get("strategy"));
            String name = (raw == null || raw.isBlank())
                    ? STRATEGY_DEFAULT : raw.trim().toLowerCase(java.util.Locale.ROOT);
            return switch (name) {
                case STRATEGY_MARKDOWN -> markdown();
                case STRATEGY_CUSTOM -> new ChunkConfig(STRATEGY_CUSTOM,
                        integer(map.get("chunkSize")) == null ? DEFAULT_CHUNK_SIZE : integer(map.get("chunkSize")),
                        integer(map.get("overlap")) == null ? DEFAULT_OVERLAP : integer(map.get("overlap")),
                        map.get("boundary") == null ? ChunkBoundary.SENTENCE
                                : parseBoundary(String.valueOf(map.get("boundary"))));
                default -> defaults();
            };
        } catch (RuntimeException e) {
            return defaults();
        }
    }

    /** 落库形态：与 DB 里已有的默认 JSONB 结构对齐 */
    public Map<String, Object> toMap() {
        Map<String, Object> map = new java.util.LinkedHashMap<>();
        map.put("strategy", strategy);
        map.put("chunkSize", chunkSize);
        map.put("overlap", overlap);
        map.put("boundary", boundary.name().toLowerCase(java.util.Locale.ROOT));
        return map;
    }

    private static ChunkBoundary parseBoundary(String raw) {
        String value = raw.trim().toUpperCase(java.util.Locale.ROOT);
        try {
            return ChunkBoundary.valueOf(value);
        } catch (IllegalArgumentException e) {
            throw new com.minicoze.server.common.exception.BusinessException(
                    com.minicoze.server.common.ErrorCode.PARAM_INVALID, "不支持的切片边界：" + raw);
        }
    }

    private static void requireFixed(Integer actual, int expected, String field) {
        if (actual != null && actual != expected) {
            throw new com.minicoze.server.common.exception.BusinessException(
                    com.minicoze.server.common.ErrorCode.PARAM_INVALID,
                    "该策略下 " + field + " 固定为 " + expected);
        }
    }

    private static void requireAbsent(String boundary) {
        if (boundary != null && !boundary.isBlank()) {
            throw new com.minicoze.server.common.exception.BusinessException(
                    com.minicoze.server.common.ErrorCode.PARAM_INVALID,
                    "该策略的切片边界由策略决定，不能单独指定");
        }
    }

    private static String text(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static Integer integer(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Number number) {
            return number.intValue();
        }
        try {
            return Integer.valueOf(String.valueOf(value).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
