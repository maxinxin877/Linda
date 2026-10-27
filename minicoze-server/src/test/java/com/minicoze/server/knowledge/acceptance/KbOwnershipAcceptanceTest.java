package com.minicoze.server.knowledge.acceptance;

import static org.assertj.core.api.Assertions.assertThat;

import com.minicoze.server.knowledge.support.FakeModelServer;
import com.minicoze.server.knowledge.support.RagInfraTestBase;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * 知识库归属私有化验收（review/11 §2.1–2.5 + §2.7 / §2.13a / §2.15 的归属口径）。
 *
 * <p>场景：用户 A（{@link RagInfraTestBase#TEST_USER_ID}）建库，用户 B（9002）越权访问。
 * <ul>
 *   <li>B 的库列表里看不到 A 的库；详情 / 改名 / 删除一律 44001（不区分「不存在」与「别人的」）；</li>
 *   <li>B 挂不了 A 的库（44001）；A 挂上之后 B 解绑被拒（40300），绑定行仍然有效；</li>
 *   <li>B 看不到 A 的库的文档列表（44001）。</li>
 * </ul>
 *
 * <p>建库需要模型管理侧可查：用 {@link FakeModelServer} 起一个假的模型服务
 * （与 {@link EmbeddingDirectCallAcceptanceTest} 同一套夹具），本用例只关心归属口径，
 * 不关心模型管理本身。
 *
 * <p>🔴 <b>本用例需要 Docker</b>：{@link RagInfraTestBase} 用 Testcontainers 起真实
 * pgvector（{@code pgvector/pgvector:pg16}）跑 Flyway 迁移。本机 Docker 未启动，
 * <b>该用例在本环境无法执行</b>（只能编译通过），属于环境限制而非用例缺陷。
 */
@DisplayName("知识库归属私有化验收")
class KbOwnershipAcceptanceTest extends RagInfraTestBase {

    /** 用户 B：与默认用户 A（9001）不同的真实 JWT 身份 */
    private static final long USER_B = 9002L;

    /** 被用于越权尝试的 Agent（RAG 侧不校验 agent 归属，纯占位） */
    private static final long AGENT_ID = 970000000000000001L;

    /** 假模型服务里的可用 1024 维模型 id */
    private static final String MODEL_ACTIVE_1024 = String.valueOf(FakeModelServer.ACTIVE_MODEL_ID);

    private static final FakeModelServer MODEL = new FakeModelServer();

    @DynamicPropertySource
    static void modelProperties(DynamicPropertyRegistry registry) {
        registry.add("minicoze.model-service.base-url", MODEL::baseUrl);
    }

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
    @DisplayName("B 挂不了 A 的库（44001）；A 挂上后 B 解绑被拒（40300），绑定行仍有效")
    void bindingIsOwnerScoped() {
        String kbId = createKb("A-挂库用", MODEL_ACTIVE_1024);
        long kbPk = Long.parseLong(kbId);

        // 1) B 挂 A 的库 → 44001
        Resp bindByB = post("/agents/" + AGENT_ID + "/knowledge-bases",
                Map.of("knowledgeBaseId", kbPk), asUser(USER_B));
        assertThat(bindByB.code()).isEqualTo(44001);
        assertThat(activeBindingRows(AGENT_ID, kbPk)).isZero();

        // 2) A 挂自己的库 → 成功
        Resp bindByA = post("/agents/" + AGENT_ID + "/knowledge-bases", Map.of("knowledgeBaseId", kbPk));
        assertThat(bindByA.code()).isZero();
        assertThat(activeBindingRows(AGENT_ID, kbPk)).isEqualTo(1L);

        // 3) B 解绑 A 的绑定 → 40300，且绑定行仍然有效
        Resp unbindByB = delete("/agents/" + AGENT_ID + "/knowledge-bases/" + kbId, asUser(USER_B));
        assertThat(unbindByB.code()).isEqualTo(40300);
        assertThat(activeBindingRows(AGENT_ID, kbPk)).isEqualTo(1L);

        // 4) A 自己解绑仍然成功
        Resp unbindByA = delete("/agents/" + AGENT_ID + "/knowledge-bases/" + kbId);
        assertThat(unbindByA.code()).isZero();
        assertThat(activeBindingRows(AGENT_ID, kbPk)).isZero();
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
