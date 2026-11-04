package com.minicoze.server.knowledge.acceptance;

import static org.assertj.core.api.Assertions.assertThat;

import com.minicoze.server.knowledge.config.BindingTableContract;
import com.minicoze.server.knowledge.config.BindingTableContractVerifier;
import com.minicoze.server.knowledge.support.RagInfraTestBase;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

/**
 * 绑定表契约校验的真库验收。
 *
 * <p>核心 A 要改 {@code agent_kb_binding}，改完如果 RAG 还「跑得起来但检索恒 0 命中」，
 * 那是最坏的情况。本测试证明：契约被破坏时，RAG 能在启动期/校验期<b>明确报出来</b>，
 * 而不是等到对话链路静默失效。
 *
 * <p>破坏动作都放在事务里（DDL 在 PG 中可回滚），不影响共享的测试库。
 */
@DisplayName("绑定表契约校验（真库）")
class BindingTableContractAcceptanceTest extends RagInfraTestBase {

    @Autowired
    private BindingTableContractVerifier verifier;

    @Test
    @DisplayName("RAG 自己的建表脚本产出的结构满足契约")
    void shippedTableSatisfiesContract() {
        assertThat(verifier.checkNow()).isEmpty();
    }

    @Test
    @DisplayName("读到的列与唯一索引与契约一致")
    void snapshotMatchesContract() {
        BindingTableContract.Snapshot snapshot = verifier.readSnapshot();

        assertThat(snapshot.columnTypes())
                .containsEntry("agent_id", "bigint")
                .containsEntry("knowledge_base_id", "bigint")
                .containsEntry("enabled", "boolean")
                .containsEntry("deleted_at", "timestamp without time zone")
                .containsEntry("created_by", "bigint");

        assertThat(snapshot.indexes())
                .anyMatch(index -> index.unique()
                        && index.keyColumns().equals(List.of("agent_id", "knowledge_base_id"))
                        && BindingTableContract.normalizePredicate(index.predicate())
                                .equals(BindingTableContract.normalizePredicate("deleted_at IS NULL")));
    }

    @Test
    @Transactional
    @DisplayName("列被改名 → 校验能报出来（而不是静默 0 命中）")
    void renamedColumnBreaksContract() {
        jdbc.execute("ALTER TABLE agent_kb_binding RENAME COLUMN enabled TO is_active");

        assertThat(verifier.checkNow())
                .anyMatch(v -> v.contains("列 enabled 缺失"));
    }

    @Test
    @Transactional
    @DisplayName("列类型被改 → 校验能报出来")
    void wrongColumnTypeBreaksContract() {
        // boolean → smallint 没有自动转换：默认值 TRUE 也得先摘掉
        jdbc.execute("ALTER TABLE agent_kb_binding ALTER COLUMN enabled DROP DEFAULT");
        jdbc.execute("ALTER TABLE agent_kb_binding ALTER COLUMN enabled TYPE smallint "
                + "USING (CASE WHEN enabled THEN 1 ELSE 0 END)::smallint");

        assertThat(verifier.checkNow())
                .anyMatch(v -> v.contains("列 enabled 类型应为 boolean"));
    }

    @Test
    @Transactional
    @DisplayName("唯一索引被改成三列 → 校验能报出 ON CONFLICT 失配")
    void reshapedUniqueIndexBreaksContract() {
        jdbc.execute("ALTER TABLE agent_kb_binding ADD COLUMN agent_version_id BIGINT");
        jdbc.execute("DROP INDEX uk_agent_kb_active");
        jdbc.execute("CREATE UNIQUE INDEX uk_agent_kb_active ON agent_kb_binding "
                + "(agent_id, agent_version_id, knowledge_base_id) WHERE deleted_at IS NULL");

        assertThat(verifier.checkNow())
                .anyMatch(v -> v.contains("ON CONFLICT") && v.contains("42P10"));
    }

    @Test
    @Transactional
    @DisplayName("唯一索引被删 → 校验能报出索引缺失")
    void droppedUniqueIndexBreaksContract() {
        jdbc.execute("DROP INDEX uk_agent_kb_active");

        assertThat(verifier.checkNow())
                .anyMatch(v -> v.contains("找不到与 ON CONFLICT 目标匹配的唯一索引"));
    }
}
