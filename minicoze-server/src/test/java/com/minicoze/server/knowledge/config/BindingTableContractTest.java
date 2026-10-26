package com.minicoze.server.knowledge.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 绑定表契约的纯逻辑校验（不需要数据库）。
 *
 * <p>覆盖「核心 A 改表」可能出现的各种破坏形态，断言每一种都能被检出并说清后果。
 */
@DisplayName("绑定表结构契约")
class BindingTableContractTest {

    private static final String CONFLICT_INDEX = "uk_agent_kb_active";

    private static BindingTableContract.Snapshot healthy() {
        Map<String, String> columns = new LinkedHashMap<>();
        BindingTableContract.REQUIRED_COLUMNS.forEach((name, type) -> columns.put(name, type));
        return new BindingTableContract.Snapshot(columns, List.of(conflictIndex()));
    }

    private static BindingTableContract.IndexInfo conflictIndex() {
        return new BindingTableContract.IndexInfo(CONFLICT_INDEX, true,
                List.of("agent_id", "knowledge_base_id"), "(deleted_at IS NULL)");
    }

    @Test
    @DisplayName("契约完好 → 无破坏项")
    void healthyTablePasses() {
        assertThat(BindingTableContract.verify(healthy())).isEmpty();
        assertThat(BindingTableContract.semanticWarnings(healthy())).isEmpty();
    }

    @Test
    @DisplayName("表不存在 → 报出表级破坏项")
    void missingTableIsDetected() {
        BindingTableContract.Snapshot snapshot =
                new BindingTableContract.Snapshot(Map.of(), List.of());
        assertThat(BindingTableContract.verify(snapshot))
                .anyMatch(v -> v.contains("agent_kb_binding") && v.contains("表不存在"));
    }

    @Test
    @DisplayName("列被改名 → 报出缺失列并说明 RAG 用它做什么")
    void renamedColumnIsDetected() {
        Map<String, String> columns = new LinkedHashMap<>();
        BindingTableContract.REQUIRED_COLUMNS.forEach((name, type) -> columns.put(name, type));
        columns.remove("enabled");
        columns.put("is_active", "boolean");

        assertThat(BindingTableContract.verify(new BindingTableContract.Snapshot(columns, List.of(conflictIndex()))))
                .anyMatch(v -> v.contains("列 enabled 缺失"))
                .anyMatch(v -> v.contains("0 命中"));
    }

    @Test
    @DisplayName("列类型被改 → 报出类型不符")
    void wrongColumnTypeIsDetected() {
        Map<String, String> columns = new LinkedHashMap<>();
        BindingTableContract.REQUIRED_COLUMNS.forEach((name, type) -> columns.put(name, type));
        columns.put("enabled", "smallint");

        assertThat(BindingTableContract.verify(new BindingTableContract.Snapshot(columns, List.of(conflictIndex()))))
                .anyMatch(v -> v.contains("列 enabled 类型应为 boolean，实际 smallint"));
    }

    @Test
    @DisplayName("归属列被改名 → 报出越权风险（created_by 缺失）")
    void ownershipColumnIsGuarded() {
        Map<String, String> columns = new LinkedHashMap<>();
        BindingTableContract.REQUIRED_COLUMNS.forEach((name, type) -> columns.put(name, type));
        columns.remove("created_by");

        assertThat(BindingTableContract.verify(new BindingTableContract.Snapshot(columns, List.of(conflictIndex()))))
                .anyMatch(v -> v.contains("列 created_by 缺失"))
                .anyMatch(v -> v.contains("越权") || v.contains("解别人的绑定"));
    }

    @Test
    @DisplayName("唯一索引被改成三列（加版本维度）→ 报出 ON CONFLICT 失配")
    void conflictIndexShapeChangeIsDetected() {
        List<BindingTableContract.IndexInfo> indexes = List.of(
                new BindingTableContract.IndexInfo(CONFLICT_INDEX, true,
                        List.of("agent_id", "agent_version_id", "knowledge_base_id"), "(deleted_at IS NULL)"));

        assertThat(BindingTableContract.verify(new BindingTableContract.Snapshot(healthy().columnTypes(), indexes)))
                .anyMatch(v -> v.contains("ON CONFLICT"))
                .anyMatch(v -> v.contains("42P10"));
    }

    @Test
    @DisplayName("唯一索引丢失 → 报出索引缺失")
    void missingConflictIndexIsDetected() {
        List<BindingTableContract.IndexInfo> indexes = List.of(
                new BindingTableContract.IndexInfo("idx_bind_agent", false, List.of("agent_id"), null));

        assertThat(BindingTableContract.verify(new BindingTableContract.Snapshot(healthy().columnTypes(), indexes)))
                .anyMatch(v -> v.contains("找不到与 ON CONFLICT 目标匹配的唯一索引"));
    }

    @Test
    @DisplayName("谓词从软删改成别的 → 报出索引不匹配")
    void changedPredicateIsDetected() {
        List<BindingTableContract.IndexInfo> indexes = List.of(
                new BindingTableContract.IndexInfo(CONFLICT_INDEX, true,
                        List.of("agent_id", "knowledge_base_id"), "(deleted_at IS NULL AND enabled = TRUE)"));

        assertThat(BindingTableContract.verify(new BindingTableContract.Snapshot(healthy().columnTypes(), indexes)))
                .anyMatch(v -> v.contains("找不到与 ON CONFLICT 目标匹配的唯一索引"));
    }

    @Test
    @DisplayName("引入 agent_version_id → 不算破坏，但必须提醒版本混用风险")
    void agentVersionColumnOnlyWarns() {
        Map<String, String> columns = new LinkedHashMap<>();
        BindingTableContract.REQUIRED_COLUMNS.forEach((name, type) -> columns.put(name, type));
        columns.put("agent_version_id", "bigint");

        BindingTableContract.Snapshot snapshot =
                new BindingTableContract.Snapshot(columns, List.of(conflictIndex()));
        assertThat(BindingTableContract.verify(snapshot)).isEmpty();
        assertThat(BindingTableContract.semanticWarnings(snapshot))
                .anyMatch(w -> w.contains("agent_version_id") && w.contains("版本"));
    }

    @Test
    @DisplayName("谓词归一化：PG 渲染成 (deleted_at IS NULL) 也能匹配")
    void predicateNormalization() {
        assertThat(BindingTableContract.normalizePredicate("(deleted_at IS NULL)"))
                .isEqualTo(BindingTableContract.normalizePredicate("deleted_at is null"));
        assertThat(BindingTableContract.normalizePredicate(null)).isEmpty();
    }

    @Test
    @DisplayName("破坏项必须能指出是哪一列、用来做什么")
    void violationsExplainTheDependency() {
        Map<String, String> broken = new LinkedHashMap<>();
        BindingTableContract.REQUIRED_COLUMNS.forEach((name, type) -> broken.put(name, type));
        broken.remove("knowledge_base_id");

        List<String> violations = BindingTableContract.verify(
                new BindingTableContract.Snapshot(broken, List.of(conflictIndex())));
        assertThat(violations).hasSize(1);
        assertThat(violations.get(0)).contains("knowledge_base_id").contains("检索 JOIN");
    }

    @Test
    @DisplayName("归属声明：DDL 归 Agent 模块，RAG 只消费")
    void ownershipIsDeclared() {
        assertThat(BindingTableContract.OWNER_MODULE).contains("Agent");
        assertThat(BindingTableContract.OWNERSHIP_NOTE)
                .contains("DDL")
                .contains("只消费")
                .contains("IF NOT EXISTS");
    }

    @Test
    @DisplayName("迁移要求必须覆盖三个致命点：版本号、42P07、42P10")
    void migrationRequirementsCoverTheFatalCases() {
        assertThat(BindingTableContract.MIGRATION_REQUIREMENTS)
                .anyMatch(r -> r.contains("V1.1.3") && r.contains("outOfOrder"))
                .anyMatch(r -> r.contains("42P07") && r.contains("IF NOT EXISTS"))
                .anyMatch(r -> r.contains("42P10") && r.contains("uk_agent_kb_active"))
                .anyMatch(r -> r.contains("软删"));
    }

    @Test
    @DisplayName("校验失败文案必须自带：表归谁、坏了会怎样、迁移该怎么写")
    void failureMessageIsSelfContained() {
        String message = BindingTableContractVerifier.buildFailureMessage(
                List.of("列 enabled 缺失 —— 检索恒 0 命中"));

        assertThat(message)
                .contains(BindingTableContract.TABLE)
                .contains(BindingTableContract.OWNER_MODULE)
                .contains("列 enabled 缺失")
                .contains("42P07")
                .contains("42P10");
    }
}
