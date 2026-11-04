package com.minicoze.server.mock;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * mock 向量的确定性契约测试。
 *
 * <p>检索链路（建库 → 分块 → 向量化 → 检索）依赖「同一文本恒得同一向量」与
 * 「相关文本余弦能越过默认 minScore 0.7、无关文本≈0」，否则检索恒 0 命中，
 * 看起来像 RAG 链路坏了。
 */
@DisplayName("Mock 嵌入向量")
class MockEmbeddingVectorsTest {

    /** RAG 侧默认 minScore（见 RetrieverServiceImpl.DEFAULT_MIN_SCORE） */
    private static final double DEFAULT_MIN_SCORE = 0.7d;

    @Test
    @DisplayName("同一文本恒得同一向量（确定性）")
    void sameTextSameVector() {
        float[] a = MockEmbeddingVectors.vectorOf("退货政策怎么申请", 1024);
        float[] b = MockEmbeddingVectors.vectorOf("退货政策怎么申请", 1024);
        assertThat(a).containsExactly(b);
    }

    @Test
    @DisplayName("维度可配：1024 / 1536（跟随 modelConfigId）")
    void configurableDim() {
        assertThat(MockEmbeddingVectors.vectorOf("退货", 1024)).hasSize(1024);
        assertThat(MockEmbeddingVectors.vectorOf("退货", 1536)).hasSize(1536);
    }

    @Test
    @DisplayName("向量非零（pgvector 余弦遇零向量会 NaN）")
    void neverZeroVector() {
        assertThat(anyNonZero(MockEmbeddingVectors.vectorOf("", 1024))).isTrue();
        assertThat(anyNonZero(MockEmbeddingVectors.vectorOf("退货政策", 1024))).isTrue();
    }

    @Test
    @DisplayName("不同文本的向量不同（主题内关键词微扰生效）")
    void differentTextsDiffer() {
        assertThat(MockEmbeddingVectors.vectorOf("退货政策", 1024))
                .isNotEqualTo(MockEmbeddingVectors.vectorOf("退款政策", 1024));
    }

    @Test
    @DisplayName("验收①：短 query 对 ≥5 关键词的长 chunk，余弦 > 0.7（目标 ≥0.85）")
    void shortQueryAgainstLongChunkStaysAboveThreshold() {
        float[] query = MockEmbeddingVectors.vectorOf("退货政策", 1024);
        // 5 个关键词，全部落在「退货售后」主题
        float[] chunk = MockEmbeddingVectors.vectorOf("退货 换货 退款 退换货 售后", 1024);

        double related = cosine(query, chunk);
        System.out.println("[验收①] 退货政策 vs 5关键词退货主题 chunk 余弦 = " + related);

        assertThat(related).isGreaterThan(DEFAULT_MIN_SCORE);
        assertThat(related).isGreaterThanOrEqualTo(0.85d);
    }

    @Test
    @DisplayName("验收②：同一 query 对无关文本余弦 < 0.3")
    void unrelatedTextScoresNearZero() {
        float[] query = MockEmbeddingVectors.vectorOf("退货政策", 1024);
        float[] unrelated = MockEmbeddingVectors.vectorOf("数据库索引与网络协议的心跳机制设计", 1024);

        double unrelatedScore = cosine(query, unrelated);
        System.out.println("[验收②] 退货政策 vs 数据库/网络协议 chunk 余弦 = " + unrelatedScore);

        assertThat(unrelatedScore).isLessThan(0.3d);
    }

    @Test
    @DisplayName("验收③：同一文本重复调用、跨两个同维 modelConfigId，向量字节一致")
    void byteIdenticalAcrossCallsAndModelConfigs() {
        float[] first = MockEmbeddingVectors.vectorOf("退货政策怎么申请", 1024);
        float[] again = MockEmbeddingVectors.vectorOf("退货政策怎么申请", 1024);
        // 1900000000000000001（1024 维）与 1900000000000000002（1024 维）走同一条向量路径
        float[] fromActiveModel = MockEmbeddingVectors.vectorOf(
                "退货政策怎么申请", MockModelCatalog.find(MockModelCatalog.ID_ACTIVE_1024).orElseThrow().embeddingDim());
        float[] fromDisabledModel = MockEmbeddingVectors.vectorOf(
                "退货政策怎么申请", MockModelCatalog.find(MockModelCatalog.ID_DISABLED).orElseThrow().embeddingDim());

        assertThat(Arrays.equals(first, again)).isTrue();
        assertThat(Arrays.equals(first, fromActiveModel)).isTrue();
        assertThat(Arrays.equals(first, fromDisabledModel)).isTrue();
    }

    @Test
    @DisplayName("验收④：不同维度（1024 / 1536）返回对应分量数")
    void differentDimHasCorrectComponentCount() {
        assertThat(MockEmbeddingVectors.vectorOf("退货政策", 1024)).hasSize(1024);
        assertThat(MockEmbeddingVectors.vectorOf("退货政策", 1536)).hasSize(1536);
        assertThat(MockEmbeddingVectors.vectorOf("退货政策", 1024)).isNotEqualTo(
                MockEmbeddingVectors.vectorOf("退货政策", 1536));
    }

    @Test
    @DisplayName("验收⑤：同主题近义改写余弦远高于无关文本")
    void synonymWithinTopicBeatsUnrelated() {
        float[] query = MockEmbeddingVectors.vectorOf("如何注册模型", 1024);
        float[] synonym = MockEmbeddingVectors.vectorOf("怎么注册模型", 1024);
        float[] unrelated = MockEmbeddingVectors.vectorOf("数据库索引与网络协议的心跳机制设计", 1024);

        double synonymScore = cosine(query, synonym);
        double unrelatedScore = cosine(query, unrelated);
        System.out.println("[验收⑤] 如何注册模型 vs 怎么注册模型 余弦 = " + synonymScore
                + "；vs 无关文本 = " + unrelatedScore);

        assertThat(synonymScore).isGreaterThan(0.8d);
        assertThat(synonymScore).isGreaterThan(unrelatedScore + 0.5d);
        assertThat(unrelatedScore).isLessThan(0.3d);
    }

    @Test
    @DisplayName("共享主题的文本余弦 > 0.7，且显著高于无关文本")
    void relatedTextIsCloser() {
        float[] query = MockEmbeddingVectors.vectorOf("退货政策", 1024);
        float[] chunk = MockEmbeddingVectors.vectorOf("关于退货政策与退款说明", 1024);
        float[] unrelated = MockEmbeddingVectors.vectorOf("发货与物流时效说明", 1024);

        double related = cosine(query, chunk);
        double unrelatedScore = cosine(query, unrelated);

        assertThat(related).isGreaterThan(DEFAULT_MIN_SCORE);
        assertThat(unrelatedScore).isLessThan(DEFAULT_MIN_SCORE);
        assertThat(related).isGreaterThan(unrelatedScore);
    }

    private static boolean anyNonZero(float[] vector) {
        for (float v : vector) {
            if (v != 0.0f) {
                return true;
            }
        }
        return false;
    }

    private static double cosine(float[] a, float[] b) {
        double dot = 0.0d;
        double na = 0.0d;
        double nb = 0.0d;
        for (int i = 0; i < Math.min(a.length, b.length); i++) {
            dot += (double) a[i] * b[i];
            na += (double) a[i] * a[i];
            nb += (double) b[i] * b[i];
        }
        if (na == 0.0d || nb == 0.0d) {
            return 0.0d;
        }
        return dot / (Math.sqrt(na) * Math.sqrt(nb));
    }
}
