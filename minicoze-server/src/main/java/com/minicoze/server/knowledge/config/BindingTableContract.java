package com.minicoze.server.knowledge.config;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * {@code agent_kb_binding} 表结构契约。
 *
 * <p>这张表<b>归核心 A（Agent 模块）所有</b>：DDL、写入（挂库/解绑）都在核心 A，
 * RAG <b>只读</b> —— 检索时按 agent 过滤绑定库、复用绑定上的 topK / 阈值。
 * 一旦列名、类型或唯一索引被改动，RAG 侧会出现两类后果：
 *
 * <ul>
 *   <li><b>显式报错</b>：SQL 报 {@code column ... does not exist} → 对话检索 500；</li>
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
 * 核心 A 自己的 {@code ON CONFLICT} 目标会失配，此时会作为破坏项报出。
 */
public final class BindingTableContract {

    /** 表名 */
    public static final String TABLE = "agent_kb_binding";

    /** 表的归属模块：DDL 由 Agent 模块（核心 A）负责搭建与演进 */
    public static final String OWNER_MODULE = "Agent 模块（核心 A）";

    /**
     * 归属说明。
     *
     * <p>🔴 RAG <b>不拥有</b>这张表的 DDL：RAG 迁移链（{@code V1.1__kb_tables.sql}）里那段
     * {@code CREATE TABLE IF NOT EXISTS} 是历史遗留的 no-op 兜底（RAG 独立起库时自建表用），
     * 新库上 core A 的迁移排在前面，语句会被自动跳过；存量库上表已存在，同样是 no-op。
     * 表结构的任何演进与写入（挂库/解绑）都由 core A 负责，RAG 只<b>读</b>
     * （按 agent 过滤绑定库、复用绑定上的 topK / 阈值）。
     */
    public static final String OWNERSHIP_NOTE = "DDL 与写入由 " + OWNER_MODULE + " 负责；"
            + "RAG 只读这张表（按 agent 过滤的检索读取），"
            + "RAG 迁移链里的建表语句只是历史遗留的 IF NOT EXISTS no-op 兜底，不构成表结构的所有权。";

    /**
     * core A 迁移这张表时必须遵守的写法要求。
     *
     * <p>校验失败时随报错一起打印：让改表的人当场看到「怎么写才不会把 RAG 弄坏」。
     */
    public static final List<String> MIGRATION_REQUIREMENTS = List.of(
            "版本号必须晚于 RAG 的 V1.1.3：项目 Flyway 未开 outOfOrder，用 V1.0 会被 validate 直接拒绝"
                    + "（Detected resolved migration not applied to database: 1.0），应用起不来",
            "存量库（dev/test/prod 已跑到 V1.1.3）的 agent_kb_binding 已由 RAG 的 V1.1 建好，"
                    + "core A 的迁移必须写 CREATE TABLE IF NOT EXISTS 或只写 ALTER，"
                    + "否则报 42P07 relation already exists，应用起不来",
            "唯一索引必须叫 uk_agent_kb_active，且列与谓词逐字保持 "
                    + "UNIQUE (agent_id, knowledge_base_id) WHERE deleted_at IS NULL —— "
                    + "否则核心 A 的挂库写入（ON CONFLICT）报 42P10",
            "解绑必须软删（写 deleted_at），不能物理删 —— RAG 所有查询都带 deleted_at IS NULL 谓词");

    /**
     * 核心 A 挂库写入使用的 ON CONFLICT 目标。
     *
     * <p>🔴 PG 要求 ON CONFLICT 的目标与唯一索引<b>逐字匹配</b>（列 + 部分索引谓词），
     * 否则报 {@code 42P10: there is no unique or exclusion constraint matching the
     * ON CONFLICT specification}，核心 A 的挂库接口每次 500。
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
        dependency.put("id", "绑定行主键");
        dependency.put("agent_id", "对话检索按 agent 过滤绑定库");
        dependency.put("knowledge_base_id", "检索 JOIN 绑定表");
        dependency.put("enabled", "绑定是否生效；映射不上会变成 null，所有绑定库被跳过 → 检索恒 0 命中");
        dependency.put("top_k", "绑定的 topK 覆盖全局默认 5");
        dependency.put("score_threshold", "绑定的相似度阈值覆盖全局默认 0.35");
        dependency.put("created_by", "绑定归属（由核心 A 维护，RAG 不读）");
        dependency.put("created_at", "绑定行排序");
        dependency.put("updated_at", "更新时间戳（由核心 A 维护，RAG 不读）");
        dependency.put("deleted_at", "软删标记：RAG 的查询条件都带 deleted_at IS NULL 谓词");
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
            violations.add(TABLE + " 表不存在或当前 schema 不可见 —— RAG 的按 agent 过滤的检索依赖它");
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
                    + "）—— 索引一旦变形，核心 A 的挂库写入会报 42P10；现有索引：" + describeIndexes(snapshot.indexes()));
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
