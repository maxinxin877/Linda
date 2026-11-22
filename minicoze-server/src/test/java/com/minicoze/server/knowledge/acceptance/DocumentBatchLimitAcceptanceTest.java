package com.minicoze.server.knowledge.acceptance;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.minicoze.server.knowledge.support.Fixtures;
import com.minicoze.server.knowledge.support.RagIntegrationTestBase;
import com.minicoze.server.knowledge.support.StubModelCatalogConfig;
import com.minicoze.server.knowledge.support.TestFileServer;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * 回归：整篇文档切出超过 10 个切片时，必须能正常索引成 READY。
 *
 * 缺陷本体：DashScope 百炼的 OpenAI 兼容 {@code /embeddings} 单次最多收 10 条 input，
 * 多一条就 400；而 400 不可重试 → 整批判失败 → 整篇文档在 EMBEDDING 阶段判 FAILED。
 * 现象是「文档只要切出超过 10 个切片就必然入库失败」。
 *
 * 为什么必须在验收层覆盖：单测只能证明 {@code DirectEmbedder} 会拆批，
 * 证明不了「索引 Job 把整篇内容交给 Embedder」这条真实链路上确实不再失败。
 * 而这条链路正是用户能看见的那个现象。
 *
 * 用例前置条件一：{@code RagInfraTestBase} 把 {@code embed-batch-size} 设成 2
 * （那是给「分批条数」断言用的），本用例要复现的是「配置值大于服务商上限」的场景，
 * 所以必须把批大小调回 32 —— 用 {@link DynamicPropertySource} 覆盖
 * （它比 {@code @TestPropertySource} 优先，见 {@code MockModelServiceAcceptanceTest} 的同款做法）。
 *
 * 用例前置条件二：共享的服务商替身已按真实口径设了「单批最多 10 条」的闸门
 * （见 {@code StubModelCatalogConfig}）。替身不拒超限批次的话，本用例在缺陷未修复时也会绿。
 */
@DisplayName("Stage 3 - 超过 10 个切片的文档能正常索引")
class DocumentBatchLimitAcceptanceTest extends RagIntegrationTestBase {

    /** 复现缺陷的配置：批大小 32 > 服务商上限 10（缺陷未修复时这就是默认值） */
    @DynamicPropertySource
    static void oversizedBatchSize(DynamicPropertyRegistry registry) {
        registry.add("minicoze.knowledge.embed-batch-size", () -> 32);
    }

    @BeforeEach
    void resetBatchObservation() {
        StubModelCatalogConfig.clearObservedBatchSizes();
    }

    @Test
    @DisplayName("切出 10 个以上切片 → READY、向量全写、每批 ≤ 10 条")
    void documentWithMoreThanTenChunksIndexesSuccessfully() {
        String kbId = createKb("批量上限库");
        // 1200 字按 500/50 切出 3 片；重复 6 遍 → 约 16 片，超过上限
        String content = Fixtures.text1200().repeat(6);
        String docId = registerTextDoc(kbId, "many-chunks-" + System.nanoTime() + ".txt", content);

        JsonNode status = awaitDocStatus(docId, "READY", "FAILED");

        assertThat(status.path("status").asText())
                .as("超过 10 个切片的文档必须索引成功，失败说明批量上限没兜住：%s", status)
                .isEqualTo("READY");
        assertThat(status.path("totalChunks").asInt()).isGreaterThan(10);
        assertThat(status.path("failedReason").isNull()).isTrue();

        // 向量与切片数一致：不能只写了一半
        assertThat(vectorCount(docId)).isEqualTo(status.path("totalChunks").asLong());

        // 每批条数都必须 ≤ 服务商上限
        assertThat(StubModelCatalogConfig.observedBatchSizes())
                .as("每批 input 条数必须 ≤ 服务商上限")
                .allSatisfy(size -> assertThat(size).isLessThanOrEqualTo(10));
        // 必须出现恰好 10 条的批：证明配置真的被调到 32 了（而不是基类的 2），
        // 且确实被代码级闸门压到了 10。没有这一条，「≤10」在 batch=2 时也成立 → 假绿。
        assertThat(StubModelCatalogConfig.observedBatchSizes())
                .as("配置 32 时必须出现恰好 10 条的批（证明代码级闸门生效）")
                .contains(10);
    }

    @Test
    @DisplayName("切出 3 个切片（未超限）→ 行为不变，仍是 READY")
    void smallDocumentStillWorks() {
        String kbId = createKb("小文档库");
        String docId = registerTextDoc(kbId, "small-" + System.nanoTime() + ".txt", Fixtures.text1200());

        JsonNode status = awaitDocStatus(docId, "READY", "FAILED");
        assertThat(status.path("status").asText()).isEqualTo("READY");
        assertThat(status.path("totalChunks").asInt()).isEqualTo(3);
    }

    @Test
    @DisplayName("custom 小块（100 字）→ 切片数暴涨到 30+ 时仍能索引成功")
    void manyChunksWithCustomSmallChunkSize() {
        String kbId = createKb("小块库");
        String url = TestFileServer.serve("many.txt", TestFileServer.utf8(Fixtures.text1200().repeat(3)));
        Resp registered = post("/knowledge-bases/" + kbId + "/documents", Map.of(
                "fileId", "1900000000000000001",
                "fileName", "many.txt",
                "fileUrl", url,
                "chunkConfig", Map.of("strategy", "custom", "chunkSize", 100, "overlap", 0,
                        "boundary", "char")));
        assertThat(registered.code()).as("register doc: %s", registered.body()).isZero();
        String docId = registered.data().path("docId").asText();

        JsonNode status = awaitDocStatus(docId, "READY", "FAILED");

        assertThat(status.path("status").asText())
                .as("几十个切片的文档也必须索引成功：%s", status)
                .isEqualTo("READY");
        assertThat(status.path("totalChunks").asInt()).isGreaterThan(10);
        assertThat(vectorCount(docId)).isEqualTo(status.path("totalChunks").asLong());
    }
}
