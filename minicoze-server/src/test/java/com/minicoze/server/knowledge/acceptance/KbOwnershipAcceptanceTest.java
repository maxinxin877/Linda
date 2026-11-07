package com.minicoze.server.knowledge.acceptance;

import static org.assertj.core.api.Assertions.assertThat;

import com.minicoze.server.knowledge.support.RagIntegrationTestBase;
import com.minicoze.server.knowledge.support.StubModelCatalogConfig;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 知识库归属私有化验收（review/11 §2.1–2.5 + §2.7 / §2.13a / §2.15 的归属口径）。
 *
 * 场景：用户 A（{@link RagInfraTestBase#TEST_USER_ID}）建库，用户 B（9002）越权访问。
 * - B 的库列表里看不到 A 的库；详情 / 改名 / 删除一律 44001（不区分「不存在」与「别人的」）；
 * - B 操作 A 的 Agent 一律 40400；A 自己的绑定 / 解绑正常；
 * - B 看不到 A 的库的文档列表（44001）。
 *
 * 建库需要模型目录可查：合入基础 D 后目录改为进程内读取 model_config，
 * 因此继承 {@link RagIntegrationTestBase} 用 StubModelCatalogConfig 的进程内目录，
 * 不再起 HTTP 假模型服务（旧的 FakeModelServer 随合并删除）。
 *
 * 需要 Docker：{@link RagInfraTestBase} 用 Testcontainers 起真实 pgvector
 * （pgvector/pgvector:pg16）跑 Flyway 迁移。
 */
@DisplayName("知识库归属私有化验收")
class KbOwnershipAcceptanceTest extends RagIntegrationTestBase {

    /** 用户 B：与默认用户 A（9001）不同的真实 JWT 身份 */
    private static final long USER_B = 9002L;

/**
     * 被用于越权尝试的 Agent，用例内真建（见 {@link #createAgent(String)}）。
     *
     * 绑定入口合并到核心 A 后，写绑定会先校验 agent 行归属，假 id 直接 40400。
     */
    private Long AGENT_ID;

    /** 进程内 stub 目录里的可用 1024 维模型 id */
    private static final String MODEL_ACTIVE_1024 = StubModelCatalogConfig.ACTIVE_1024;

    @Test
    @DisplayName("B 看不到 A 的库：列表不出现 + 详情/改名/删除都是 44001，A 自己仍可读")
    void otherUserCannotSeeOrTouchKb() {
        String kbId = createKb("A-私有库", MODEL_ACTIVE_1024);

        // 1) B 的分页列表里没有 A 的库
        Resp list = get("/knowledge-bases", asUser(USER_B));
        assertThat(list.code()).isZero();
        assertThat(list.data().path("total").asLong()).isZero();
        assertThat(list.data().path("list").size()).isZero();

        // 2) 详情 / 改名 / 删除一律 44001（对外不区分「不存在」与「属于别人」）
        Resp detail = get("/knowledge-bases/" + kbId, asUser(USER_B));
        assertThat(detail.code()).isEqualTo(44001);

        Resp renamed = put("/knowledge-bases/" + kbId,
                Map.of("name", "B-改名"), asUser(USER_B));
        assertThat(renamed.code()).isEqualTo(44001);

        Resp deleted = delete("/knowledge-bases/" + kbId, asUser(USER_B));
        assertThat(deleted.code()).isEqualTo(44001);

        // 3) 越权尝试之后，A 的库完好，A 仍可读
        Resp ownerDetail = get("/knowledge-bases/" + kbId);
        assertThat(ownerDetail.code()).isZero();
        assertThat(ownerDetail.data().path("name").asText()).isEqualTo("A-私有库");

        Resp ownerList = get("/knowledge-bases");
        assertThat(ownerList.code()).isZero();
        assertThat(ownerList.data().path("total").asLong()).isEqualTo(1L);
        assertThat(ownerList.data().path("list").get(0).path("kbId").asText()).isEqualTo(kbId);
    }

    @Test
    @DisplayName("Agent 归属：B 挂不到 A 的 Agent（非归属方一律 40400）")
    void bindingIsOwnerScoped() {
        String kbId = createKb("A-挂库用", MODEL_ACTIVE_1024);
        long kbPk = Long.parseLong(kbId);
        AGENT_ID = createAgent("owner-scope-a-" + System.nanoTime());

        // B 去操作 A 的 Agent → A 侧 requireAgent 只认归属，回 40400（不区分不存在/别人的）
        Resp bindByB = put("/agents/" + AGENT_ID + "/knowledge-bases",
                Map.of("items", List.of(Map.of("knowledgeBaseId", kbPk))), asUser(USER_B));
        assertThat(bindByB.code()).as("B 绑 A 的 agent: %s", bindByB.body()).isEqualTo(40400);
        assertThat(activeBindingRows(AGENT_ID, kbPk)).isZero();

        // A 挂自己的库 → 成功
        Resp bindByA = put("/agents/" + AGENT_ID + "/knowledge-bases",
                Map.of("items", List.of(Map.of("knowledgeBaseId", kbPk))));
        assertThat(bindByA.code()).as("A 绑自己的库: %s", bindByA.body()).isZero();
        assertThat(activeBindingRows(AGENT_ID, kbPk)).isEqualTo(1L);

        // B 解绑 A 的绑定 → 40400，且绑定行仍然有效
        Resp unbindByB = delete("/agents/" + AGENT_ID + "/knowledge-bases/" + kbId, asUser(USER_B));
        assertThat(unbindByB.code()).as("B 解绑 A 的绑定: %s", unbindByB.body()).isEqualTo(40400);
        assertThat(activeBindingRows(AGENT_ID, kbPk)).isEqualTo(1L);

        // A 自己解绑仍然成功
        Resp unbindByA = delete("/agents/" + AGENT_ID + "/knowledge-bases/" + kbId);
        assertThat(unbindByA.code()).isZero();
        assertThat(activeBindingRows(AGENT_ID, kbPk)).isZero();
    }

    /**
     * 知识库归属在绑定环节的校验。
     *
     * <p>🔒 <b>已修复</b>：{@code AgentServiceImpl.saveKnowledgeBindings} 现在会校验
     * 知识库归属（{@code createdBy == 当前用户} 且 status=ACTIVE 且未软删），
     * 不满足时抛 {@code ErrorCode.NOT_FOUND}（44001），且不会写入任何绑定行。
     *
     * <p>本用例最初断言的是缺陷现状（B 能越权绑定），归属校验补上后已按预期
     * 更新为断言 44001 + 绑定行未落库。
     */
    @Test
    @DisplayName("B 不能把 A 的私有库绑到自己 Agent 上（44001，且不落库）")
    void crossUserBindingIsRejected() {
        String kbId = createKb("A-私有库越权", MODEL_ACTIVE_1024);
        long kbPk = Long.parseLong(kbId);
        long agentOfB = createAgent("owner-scope-b-" + System.nanoTime(), asUser(USER_B));

        Resp bindByB = put("/agents/" + agentOfB + "/knowledge-bases",
                Map.of("items", List.of(Map.of("knowledgeBaseId", kbPk))), asUser(USER_B));

        assertThat(bindByB.code())
                .as("知识库归属校验应拒绝越权绑定，返回 44001")
                .isEqualTo(44001);
        assertThat(activeBindingRows(agentOfB, kbPk))
                .as("越权绑定必须不落库")
                .isZero();
    }

    @Test
    @DisplayName("B 看不到 A 的库的文档列表（44001）")
    void otherUserCannotListDocuments() {
        String kbId = createKb("A-文档库", MODEL_ACTIVE_1024);
        String docId = createReadyTextDoc(kbId, "退换货政策说明");

        Resp ownerDocs = get("/knowledge-bases/" + kbId + "/documents");
        assertThat(ownerDocs.code()).isZero();
        assertThat(ownerDocs.data().path("total").asLong()).isEqualTo(1L);
        assertThat(ownerDocs.data().path("list").get(0).path("docId").asText()).isEqualTo(docId);

        Resp otherDocs = get("/knowledge-bases/" + kbId + "/documents", asUser(USER_B));
        assertThat(otherDocs.code()).isEqualTo(44001);
        assertThat(otherDocs.data().isNull() || otherDocs.data().isMissingNode()).isTrue();
    }
}
