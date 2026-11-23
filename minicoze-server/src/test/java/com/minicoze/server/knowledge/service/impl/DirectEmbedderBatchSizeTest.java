package com.minicoze.server.knowledge.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.knowledge.service.EmbeddingCredentialProvider;
import com.minicoze.server.knowledge.support.FakeEmbeddingProviderServer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.RestClient;

/**
 * 回归：文档切出超过 10 个切片时，整篇向量化不能失败。
 *
 * 缺陷本体：DashScope 百炼的 OpenAI 兼容 {@code /embeddings} 单次最多收 10 条 input，
 * 多一条就返回 HTTP 400（{@code batch size is invalid, it should not be larger than 10}）。
 * 而 400 在本项目归为「不可重试」，整批判失败 → 整篇文档在 EMBEDDING 阶段判 FAILED。
 * 现象是「文档只要切出超过 10 个切片就必然入库失败」，而手工改单条切片却正常
 * —— 因为手工路径每次只提交 1 条。
 *
 * 防错要点：替身必须真的会拒收超限批次（{@link FakeEmbeddingProviderServer#maxInputCount(int)}），
 * 否则本用例在缺陷未修复时也会「通过」，变成假绿。
 */
@DisplayName("Embedding 批大小：超过服务商上限时自动拆批")
class DirectEmbedderBatchSizeTest {

    /** 上游单批条数上限，与 DashScope 百炼一致 */
    private static final int PROVIDER_MAX = 10;

    private static final FakeEmbeddingProviderServer PROVIDER = new FakeEmbeddingProviderServer(
            (text, dim) -> {
                float[] vector = new float[dim];
                // 把输入内容编码进向量，便于断言「顺序没被打乱」
                vector[0] = Float.parseFloat(text.replace("chunk-", ""));
                return vector;
            },
            FakeEmbeddingProviderServer.dimOf(Map.of("m-1024", 1024)));

    @BeforeEach
    void prepare() {
        PROVIDER.maxInputCount(PROVIDER_MAX);
        PROVIDER.clearObservedBatchSizes();
    }

    @AfterEach
    void restore() {
        PROVIDER.maxInputCount(0);
        PROVIDER.clearObservedBatchSizes();
    }

    @SuppressWarnings("unchecked")
    private DirectEmbedder embedder(int batchSize) {
        EmbeddingCredentialProvider provider = modelConfigId ->
                new EmbeddingCredentialProvider.EmbeddingCredential("k", PROVIDER.baseUrl(), "m-1024");
        ObjectProvider<EmbeddingCredentialProvider> holder = mock(ObjectProvider.class);
        when(holder.getIfAvailable()).thenReturn(provider);
        DirectEmbedder embedder = new DirectEmbedder(holder, RestClient.builder().build());
        ReflectionTestUtils.setField(embedder, "batchSize", batchSize);
        return embedder;
    }

    private static List<String> chunks(int count) {
        List<String> texts = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            texts.add("chunk-" + i);
        }
        return texts;
    }

    @Test
    @DisplayName("配置批大小 32（大于上游上限）→ 11 条必须拆成 10 + 1，且不失败")
    void oversizedConfiguredBatchIsSplitUnderProviderLimit() {
        List<float[]> vectors = embedder(32).embed(1L, 1024, chunks(11));

        assertThat(vectors).hasSize(11);
        assertThat(PROVIDER.observedBatchSizes())
                .as("每批条数都必须 ≤ 上游上限 %d", PROVIDER_MAX)
                .allSatisfy(size -> assertThat(size).isLessThanOrEqualTo(PROVIDER_MAX));
        assertThat(PROVIDER.observedBatchSizes()).containsExactly(10, 1);
    }

    @Test
    @DisplayName("拆批后顺序不能乱：第 i 条向量必须对应第 i 条输入")
    void orderIsPreservedAcrossBatches() {
        List<float[]> vectors = embedder(32).embed(1L, 1024, chunks(11));

        assertThat(vectors).hasSize(11);
        for (int i = 0; i < vectors.size(); i++) {
            assertThat(vectors.get(i)[0])
                    .as("第 %d 条向量必须来自第 %d 条输入", i, i)
                    .isEqualTo((float) i);
        }
    }

    @Test
    @DisplayName("刚好等于上限的条数：10 条一批，不多发也不拆碎")
    void exactlyAtLimitIsOneBatch() {
        List<float[]> vectors = embedder(32).embed(1L, 1024, chunks(10));

        assertThat(vectors).hasSize(10);
        assertThat(PROVIDER.observedBatchSizes()).containsExactly(10);
    }

    @Test
    @DisplayName("整篇 40 条（实测缺陷规模）→ 全部向量化成功，不落 FAILED")
    void wholeDocumentSizedInputSucceeds() {
        List<float[]> vectors = embedder(32).embed(1L, 1024, chunks(40));

        assertThat(vectors).hasSize(40);
        assertThat(PROVIDER.observedBatchSizes()).containsExactly(10, 10, 10, 10);
    }

    @Test
    @DisplayName("配置批大小小于上限时按配置走（运营侧主动调小仍生效）")
    void smallerConfiguredBatchIsStillHonored() {
        List<float[]> vectors = embedder(3).embed(1L, 1024, chunks(7));

        assertThat(vectors).hasSize(7);
        assertThat(PROVIDER.observedBatchSizes()).containsExactly(3, 3, 1);
    }

    @Test
    @DisplayName("配置缺失（0）→ 按上限 10 走，不会死循环也不会超限")
    void nonPositiveConfiguredBatchFallsBackToLimit() {
        List<float[]> vectors = embedder(0).embed(1L, 1024, chunks(11));

        assertThat(vectors).hasSize(11);
        assertThat(PROVIDER.observedBatchSizes()).containsExactly(10, 1);
    }

    @Test
    @DisplayName("对照：直连上游自己拒绝超限批次时，400 不可重试、只调一次")
    void providerRejectsOversizedBatchWithoutRetry() {
        // 把上游上限压到 1：客户端仍按 10 发批 → 上游 400。
        // 400 是请求本身不合法，重试多少次都一样，必须一次失败并说清原因。
        PROVIDER.maxInputCount(1);
        try {
            // calls() 是跨用例累计的，只能比增量，不能断言绝对值
            int before = PROVIDER.calls();
            assertThatThrownBy(() -> embedder(32).embed(1L, 1024, chunks(11)))
                    .isInstanceOfSatisfying(BusinessException.class,
                            e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.UPSTREAM_ERROR))
                    .isNotInstanceOf(RetryableUpstreamException.class);
            assertThat(PROVIDER.calls() - before).as("400 不应重试").isEqualTo(1);
        } finally {
            PROVIDER.maxInputCount(PROVIDER_MAX);
        }
    }
}
