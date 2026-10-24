package com.minicoze.server.knowledge.config;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * {@code agent_kb_binding} 表结构契约。
 *
 * <p>这张表的<b>读</b>（RAG 检索按 agent 过滤绑定）与<b>写</b>（RAG 挂库/解绑、删库时软删绑定行）
 * 都在 RAG 模块里，而表本身即将交给核心 A（Agent 模块）负责改。
 * 一旦列名、类型或唯一索引被改动，RAG 侧会出现两类后果：
 *
 * <ul>
 *   <li><b>显式报错</b>：SQL 报 {@code column ... does not exist} → 挂库/对话检索 500；</li>
 *   <li><b>静默失效</b>：实体字段映射不上 → 值为 null → 例如 {@code enabled} 为 null 时
 *       所有绑定库被跳过，检索恒 0 命中且 {@code code 0}，没有任何报错。</li>
 * </ul>
 *
 * <p>本类把「RAG 到底依赖这张表的什么」固化成可执行的断言，
 * 由 {@link BindingTableContractVerifier} 在启动期校验：改表后 RAG 启动即失败，
 * 而不是等到对话链路静默少召回。
 *
 * <p>⚠️ 契约只覆盖 RAG <b>实际用到</b>的列与索引，不约束核心 A 自己新增的列
 * （例如 {@code agent_version_id}）——新增列不影响 RAG，但若唯一索引被一起改动，
 * RAG 的 {@code ON CONFLICT} 目标会失配，此时会作为破坏项报出。
 */
public final class BindingTableContract {

    /** 表名 */
    public static final String TABLE = "agent_kb_binding";

    /**
     * RAG 挂库写入使用的 ON CONFLICT 目标。
     *
     * <p>🔴 PG 要求 ON CONFLICT 的目标与唯一索引<b>逐字匹配</b>（列 + 部分索引谓词），
     * 否则报 {@code 42P10: there is no unique or exclusion constraint matching the
     * ON CONFLICT specification}，挂库接口每次 500。
     */
    public static final String ON_CONFLICT_TARGET = "(agent_id, knowledge_base_id) WHERE deleted_at IS NULL";

    /** 唯一索引的关键列（顺序敏感） */
    public static final List<String> CONFLICT_INDEX_KEY_COLUMNS = List.of("agent_id", "knowledge_base_id");

    /** 唯一索引的部分谓词（归一化后比较：去括号、转小写、压空白） */
    public static final String CONFLICT_INDEX_PREDICATE = "deleted_at IS NULL";

    /** 必须存在的列 → PG data_type */
    public static final Map<String, String> REQUIRED_COLUMNS;

    /** 每列被 RAG 用在哪（校验失败时直接告诉对方「改了这个会怎样」） */
    public static final Map<String, String> COLUMN_DEPENDENCY;

    static {
        Map<String, String> columns = new LinkedHashMap<>();
        columns.put("id", "bigint");
        columns.put("agent_id", "bigint");
        columns.put("knowledge_base_id", "bigint");
        columns.put("enabled", "boolean");
        columns.put("top_k", "integer");
        columns.put("score_threshold", "numeric");
        columns.put("created_by", "bigint");
        columns.put("created_at", "timestamp without time zone");
        columns.put("updated_at", "timestamp without time zone");
        columns.put("deleted_at", "timestamp without time zone");
        REQUIRED_COLUMNS = Collections.unmodifiableMap(columns);

        Map<String, String> dependency = new LinkedHashMap<>();
        dependency.put("id", "挂库与「重绑复活原行」的主键");
        dependency.put("agent_id", "对话检索按 agent 过滤绑定库、挂库写入");
        dependency.put("knowledge_base_id", "检索 JOIN 绑定表、删知识库时软删该库全部绑定行");
        dependency.put("enabled", "绑定是否生效；映射不上会变成 null，所有绑定库被跳过 → 检索恒 0 命中");
        dependency.put("top_k", "绑定的 topK 覆盖全局默认 5");
        dependency.put("score_threshold", "绑定的相似度阈值覆盖全局默认 0.7");
        dependency.put("created_by", "绑定归属判定；映射不上会让归属校验失效（可解别人的绑定）");
        dependency.put("created_at", "绑定列表排序");
        dependency.put("updated_at", "软删与复活的时间戳");
        dependency.put("deleted_at", "软删标记：几乎所有查询条件与 ON CONFLICT 谓词都依赖它");
        COLUMN_DEPENDENCY = Collections.unmodifiableMap(dependency);
    }

    private BindingTableContract() {
    }

    /**
     * 校验实际表结构与契约的差异。
     *
     * @param snapshot 实际表结构快照
     * @return 破坏项列表；空列表表示契约完好
     */
    public static List<String> verify(Snapshot snapshot) {
        List<String> violations = new ArrayList<>();
        if (snapshot.columnTypes().isEmpty()) {
            violations.add(TABLE + " 表不存在或当前 schema 不可见 —— RAG 的挂库写入与按 agent 过滤的检索都依赖它");
            return violations;
        }
        REQUIRED_COLUMNS.forEach((name, expectedType) -> {
            String actualType = snapshot.columnTypes().get(name);
            if (actualType == null) {
                violations.add("列 " + name + " 缺失 —— " + COLUMN_DEPENDENCY.get(name));
            } else if (!actualType.equals(expectedType)) {
                violations.add("列 " + name + " 类型应为 " + expectedType + "，实际 " + actualType
                        + " —— " + COLUMN_DEPENDENCY.get(name));
            }
        });
        if (snapshot.indexes().stream().noneMatch(BindingTableContract::matchesConflictTarget)) {
            violations.add("找不到与 ON CONFLICT 目标匹配的唯一索引（需要 UNIQUE " + ON_CONFLICT_TARGET
                    + "）—— 索引一旦变形，挂库写入会报 42P10；现有索引：" + describeIndexes(snapshot.indexes()));
        }
        return violations;
    }

    /**
     * 契约未破坏、但语义上需要提醒的项（例如引入了 agent 版本列而 RAG 不按版本过滤）。
     *
     * @param snapshot 实际表结构快照
     * @return 提醒项列表；空列表表示无提醒
     */
    public static List<String> semanticWarnings(Snapshot snapshot) {
        List<String> warnings = new ArrayList<>();
        if (snapshot.columnTypes().containsKey("agent_version_id")) {
            warnings.add("表里有 agent_version_id 列，但 RAG 的绑定查询只按 agent_id 聚合，"
                    + "不区分版本 —— 同一 Agent 存在多个版本时，版本之间的绑定会被合并，"
                    + "可能检索到非当前版本的库。若核心 A 引入版本维度，需要与 RAG 对齐后同步。");
        }
        return warnings;
    }

    private static boolean matchesConflictTarget(IndexInfo index) {
        return index.unique()
                && index.keyColumns().equals(CONFLICT_INDEX_KEY_COLUMNS)
                && normalizePredicate(index.predicate()).equals(normalizePredicate(CONFLICT_INDEX_PREDICATE));
    }

    /** 谓词归一化：去括号、转小写、压空白（PG 会把谓词渲染成 {@code (deleted_at IS NULL)}） */
    public static String normalizePredicate(String predicate) {
        if (predicate == null) {
            return "";
        }
        return predicate.replace("(", " ").replace(")", " ")
                .replaceAll("\\s+", " ").trim().toLowerCase();
    }

    private static String describeIndexes(List<IndexInfo> indexes) {
        if (indexes.isEmpty()) {
            return "（无）";
        }
        List<String> parts = new ArrayList<>();
        for (IndexInfo index : indexes) {
            parts.add(index.name() + (index.unique() ? " UNIQUE" : "") + "(" + String.join(",", index.keyColumns()) + ")"
                    + (index.predicate() == null ? "" : " " + index.predicate()));
        }
        return String.join("; ", parts);
    }

    /**
     * 表结构快照。
     *
     * @param columnTypes 列名 → PG data_type
     * @param indexes     索引列表
     */
    public record Snapshot(Map<String, String> columnTypes, List<IndexInfo> indexes) {
    }

    /**
     * 索引信息。
     *
     * @param name        索引名
     * @param unique      是否唯一
     * @param keyColumns  关键列（按顺序）
     * @param predicate   部分索引谓词，无则为 null
     */
    public record IndexInfo(String name, boolean unique, List<String> keyColumns, String predicate) {
    }
}
