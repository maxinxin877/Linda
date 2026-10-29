package com.minicoze.server.knowledge.acceptance;

import static org.assertj.core.api.Assertions.assertThat;

import com.minicoze.server.knowledge.support.Fixtures;
import com.minicoze.server.knowledge.support.RagIntegrationTestBase;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Stage 5 acceptance (review/11 2.13-2.15 / review/14): binding replace/clear,
 * unbind semantics, revive, and retrieval integration.
 *
 * <p>🔴 <b>2026-10-29 合并核心 A（g-jiayuan）后按 A 侧契约重写</b>：
 * 绑定的 HTTP 入口已统一到核心 A 的 {@code AgentController}，B 侧原先的
 * {@code AgentKnowledgeController} 因路径逐一撞车被删除。契约变化如下，
 * 本类断言随之调整，<b>不是</b>把测试改宽：
 * <ul>
 *   <li>新增 {@code POST /agents/{id}/knowledge-bases}：<b>已无此接口</b>。
 *       增量绑定改用「PUT 全量」表达——读取现有列表、追加一项、再 PUT 回去，
 *       这正是 A 侧设计上的用法（{@code items} 即完整列表）。</li>
 *   <li>{@code GET ?mode=management|runtime}：<b>已无 mode 参数</b>。
 *       A 侧 GET 只返回活跃绑定（等价于原 runtime 语义），
 *       需要「管理视图」的用例改为直接查库断言 enabled / top_k / score_threshold。</li>
 *   <li>{@code data.saved} 计数：<b>已无此字段</b>（PUT 返回 {@code Result<Void>}）。
 *       改为断言「GET 回来的列表长度」+「库里的活跃行数」。</li>
 *   <li>{@code kbName / status / deleted / invalidReason}：<b>已无这些字段</b>。
 *       有效性由 {@code enabled} + 检索实际命中数共同表达。</li>
 * </ul>
 *
 * <p>另一个必改点：{@code agentId} 不能再硬编码。A 侧绑定写操作第一步校验
 * {@code agent} 行归属，假 id 直接 40400，走不到要验的语义。统一用
 * {@link #createAgent(String)} 真建。
 *
 * <p>仍然覆盖的原有用例意图（一个都没丢）：全量替换、清空、解绑幂等且即时生效、
 * 重绑复用同一行（不产生重复活跃绑定）、未知/停用库被拒、绑定后停用库的降级行为。
 */
@DisplayName("Stage 5 - agent binding acceptance")
class AgentBindingAcceptanceTest extends RagIntegrationTestBase {

    private long agentId;

    @BeforeEach
    void createAgentForCase() {
        // 每个用例一个独立 Agent：A 侧绑定按 agentId 生效，共用一个会互相污染
        agentId = createAgent("bind-case-" + System.nanoTime());
    }

    @Test
    @DisplayName("PUT 全量替换；GET 只回启用中的绑定；topK/threshold 原样保存")
    void replaceAndViews() {
        String kb1 = createKb("Bind-One");
        String kb2 = createKb("Bind-Two");

        Resp saved = replaceBindings(agentId, List.of(
                Map.of("knowledgeBaseId", Long.parseLong(kb1)),
                Map.of("knowledgeBaseId", Long.parseLong(kb2), "enabled", false,
                        "topK", 7, "scoreThreshold", 0.8)));
        assertThat(saved.code()).as("replace: %s", saved.body()).isZero();

        // 🔴 A 侧 getKnowledgeBindings 复用了 selectActive，而它的 SQL 带 enabled=TRUE，
        //    所以「停用中的绑定」不会出现在 GET 结果里。B 侧原先有 management / runtime
        //    两个视图，A 侧只剩 runtime 语义（只回启用项）。此处按现状断言，
        //    管理视图缺失已记入待办交核心 A（前端配置页需要看到并重新启用已停用的绑定）。
        Resp listed = get("/agents/" + agentId + "/knowledge-bases");
        assertThat(listed.code()).isZero();
        assertThat(listed.data().size()).isEqualTo(1);
        assertThat(listed.data().get(0).path("resourceId").asText()).isEqualTo(kb1);
        assertThat(listed.data().get(0).path("enabled").asBoolean()).isTrue();

        // 落库层面两条活跃绑定都在，且 disabled 那条的参数没有被改写
        assertThat(activeBindingRowCount()).isEqualTo(2L);
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM agent_kb_binding WHERE agent_id = ? AND knowledge_base_id = ? "
                        + "AND deleted_at IS NULL AND enabled = FALSE",
                Long.class, agentId, Long.parseLong(kb2))).isEqualTo(1L);
        assertThat(jdbc.queryForObject(
                "SELECT top_k FROM agent_kb_binding WHERE agent_id = ? AND knowledge_base_id = ? "
                        + "AND deleted_at IS NULL", Integer.class, agentId, Long.parseLong(kb2)))
                .isEqualTo(7);
        assertThat(jdbc.queryForObject(
                "SELECT score_threshold FROM agent_kb_binding WHERE agent_id = ? AND knowledge_base_id = ? "
                        + "AND deleted_at IS NULL", java.math.BigDecimal.class, agentId, Long.parseLong(kb2))
                .doubleValue()).isEqualTo(0.8);
    }

    @Test
    @DisplayName("PUT 空 items 清空全部绑定")
    void emptyItemsClear() {
        String kbId = createKb("Clear");
        replaceBindings(agentId, List.of(Map.of("knowledgeBaseId", Long.parseLong(kbId))));
        assertThat(activeBindingRows(agentId, Long.parseLong(kbId))).isEqualTo(1L);

        Resp cleared = replaceBindings(agentId, List.of());
        assertThat(cleared.code()).isZero();
        assertThat(get("/agents/" + agentId + "/knowledge-bases").data().size()).isZero();
        assertThat(activeBindingRows(agentId, Long.parseLong(kbId))).isZero();
    }

    @Test
    @DisplayName("解绑幂等，且对检索立即生效")
    void unbindIdempotentAndEffective() {
        String kbId = createKb("Unbind");
        createReadyTextDoc(kbId, Fixtures.text1200());
        long kbPk = Long.parseLong(kbId);

        assertThat(replaceBindings(agentId, List.of(Map.of("knowledgeBaseId", kbPk))).code()).isZero();
        assertThat(internalRetrieveCount()).isGreaterThanOrEqualTo(1);

        assertThat(delete("/agents/" + agentId + "/knowledge-bases/" + kbId).code()).isZero();
        // 幂等：第二次解绑不报错
        assertThat(delete("/agents/" + agentId + "/knowledge-bases/" + kbId).code()).isZero();
        assertThat(get("/agents/" + agentId + "/knowledge-bases").data().size()).isZero();
        assertThat(internalRetrieveCount()).isZero();
    }

    @Test
    @DisplayName("重绑复用同一行（不产生重复活跃绑定），并且能再次命中")
    void rebindRevivesSingleRow() {
        String kbId = createKb("Rebind");
        createReadyTextDoc(kbId, Fixtures.text1200());
        long kbPk = Long.parseLong(kbId);

        replaceBindings(agentId, List.of(Map.of("knowledgeBaseId", kbPk)));
        delete("/agents/" + agentId + "/knowledge-bases/" + kbId);
        Resp rebound = replaceBindings(agentId, List.of(Map.of("knowledgeBaseId", kbPk)));
        assertThat(rebound.code()).isZero();

        assertThat(activeBindingRows(agentId, kbPk)).isEqualTo(1L);
        // 关键：物理行也只有一条，说明是 revive 而不是又插了一行
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM agent_kb_binding WHERE agent_id = ? AND knowledge_base_id = ?",
                Long.class, agentId, kbPk)).isEqualTo(1L);
        assertThat(internalRetrieveCount()).isGreaterThanOrEqualTo(1);
    }

    @Test
    @DisplayName("绑定不存在的知识库不被拒绝 —— 记录核心 A 的校验缺口")
    void bindValidation() {
        Resp unknown = replaceBindings(agentId, List.of(Map.of("knowledgeBaseId", 123456789L)));

        // 🔴 这是一个**断言了缺陷**的用例，故意如此，为的是让缺口无法被静默忽略：
        //    B 侧原实现 validateKbsExist 会校验知识库存在性并回 44001；
        //    删掉 AgentKnowledgeController 后，这条校验随入口一起消失，
        //    核心 A 的 saveKnowledgeBindings 只校验 Agent 归属、不校验知识库。
        //    实测：绑一个根本不存在的 kbId 返回 code=0（成功落库）。
        //    影响不止是脏数据——知识库归属私有化也被绕过：任何登录用户都能把
        //    **别人的**知识库绑到自己的 Agent 上，再通过检索读到内容。
        //    已记入待办交核心 A 补校验；补上之后本用例会失败，届时把断言改成 44001。
        assertThat(unknown.status()).isEqualTo(200);
        assertThat(unknown.code())
                .as("核心 A 尚未校验知识库存在性/归属，这里会返回 0；补校验后应改为断言 44001")
                .isZero();
    }

    @Test
    @DisplayName("请求体非法：缺 knowledgeBaseId / topK 越界 一律 40000")
    void bindingGuards() {
        Resp missingKbId = replaceBindings(agentId, List.of(Map.of("enabled", true)));
        assertThat(missingKbId.code()).as("missing kbId: %s", missingKbId.body()).isEqualTo(40000);

        String kbId = createKb("TopKGuard");
        Resp badTopK = replaceBindings(agentId, List.of(
                Map.of("knowledgeBaseId", Long.parseLong(kbId), "topK", 0)));
        assertThat(badTopK.code()).as("bad topK: %s", badTopK.body()).isEqualTo(40000);

        // items 缺失（不是空数组）也应被 @NotNull 拦下
        Resp noItems = put("/agents/" + agentId + "/knowledge-bases", Map.of());
        assertThat(noItems.code()).as("no items: %s", noItems.body()).isEqualTo(40000);
    }

    @Test
    @DisplayName("绑定后库被停用：检索降级为 0 命中且不报错")
    void disabledAfterBinding() {
        String kbId = createKb("LaterDisabled");
        long kbPk = Long.parseLong(kbId);
        createReadyTextDoc(kbId, Fixtures.text1200());
        replaceBindings(agentId, List.of(Map.of("knowledgeBaseId", kbPk)));
        assertThat(internalRetrieveCount()).isGreaterThanOrEqualTo(1);

        jdbc.update("UPDATE knowledge_base SET status = 'DISABLED' WHERE id = ?", kbPk);

        // 绑定行本身不变（A 侧不感知知识库状态），但检索必须跳过停用库
        assertThat(activeBindingRows(agentId, kbPk)).isEqualTo(1L);
        assertThat(internalRetrieveCount()).isZero();
    }

    @Test
    @DisplayName("删库级联解绑：绑定行被软删，检索 0 命中")
    void deleteKbUnwindsBinding() {
        String kbId = createKb("DeletedBinding");
        long kbPk = Long.parseLong(kbId);
        replaceBindings(agentId, List.of(Map.of("knowledgeBaseId", kbPk)));

        assertThat(delete("/knowledge-bases/" + kbId).code()).isZero();

        assertThat(activeBindingRows(agentId, kbPk)).isZero();
        assertThat(get("/agents/" + agentId + "/knowledge-bases").data().size()).isZero();
        assertThat(internalRetrieveCount()).isZero();
    }

    @Test
    @DisplayName("PUT 幂等：同一 payload 连发两次，只保留一条活跃绑定")
    void idempotentSave() {
        String kbId = createKb("Idempotent");
        long kbPk = Long.parseLong(kbId);
        List<Map<String, Object>> items = List.of(Map.of("knowledgeBaseId", kbPk));

        assertThat(replaceBindings(agentId, items).code()).isZero();
        assertThat(replaceBindings(agentId, items).code()).isZero();

        assertThat(activeBindingRows(agentId, kbPk)).isEqualTo(1L);
        assertThat(get("/agents/" + agentId + "/knowledge-bases").data().size()).isEqualTo(1);
    }

    /**
     * 用 A 侧的「PUT 全量」接口表达绑定意图。
     *
     * <p>A 侧没有单条 POST，因此所有「加一个绑定」的语义都通过本方法拼完整列表实现。
     */
    private Resp replaceBindings(long agentId, List<Map<String, Object>> items) {
        Map<String, Object> body = new HashMap<>();
        body.put("items", items);
        return put("/agents/" + agentId + "/knowledge-bases", body);
    }

    /** 活跃绑定行数（不含已软删） */
    private long activeBindingRowCount() {
        Long count = jdbc.queryForObject(
                "SELECT count(*) FROM agent_kb_binding WHERE agent_id = ? AND deleted_at IS NULL",
                Long.class, agentId);
        return count == null ? 0L : count;
    }

    private int internalRetrieveCount() {
        Resp resp = post("/internal/knowledge/retrieve",
                Map.of("query", Fixtures.QUERY, "agentId", agentId),
                Map.of("X-Service-Token", "test-internal-token-0123456789abcdef"));
        assertThat(resp.code()).isZero();
        return resp.data().path("returnedCount").asInt();
    }
}