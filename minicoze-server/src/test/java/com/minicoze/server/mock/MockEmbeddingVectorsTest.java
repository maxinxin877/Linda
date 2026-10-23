package com.minicoze.server.mock;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * mock 向量的确定性契约测试。
 *
 * <p>检索链路（建库 → 分块 → 向量化 → 检索）依赖「同一文本恒得同一向量」与
 * 「命中相同关键词的文本显著相似」，否则 minScore 过滤行为不可断言。
 */
@DisplayName("Mock 嵌入向量")
class MockEmbeddingVectorsTest {

    @Test
    @DisplayName("同一文本恒得同一向量（确定性）")
    void sameTextSameVector() {
        float[] a = MockEmbeddingVectors.vectorOf("退货政策怎么申请", 1024);
        float[] b = MockEmbeddingVectors.vectorOf("退货政策怎么申请", 1024);
        assertThat(a).containsExactly(b);
    }

    @Test
    @DisplayName("维度可配：1024 / 1536")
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
    @DisplayName("共享关键词的文本余弦 > 0.7，且显著高于无关文本")
    void relatedTextIsCloser() {
        float[] query = MockEmbeddingVectors.vectorOf("退货政策", 1024);
        float[] chunk = MockEmbeddingVectors.vectorOf("关于退货政策与退款说明", 1024);
        float[] unrelated = MockEmbeddingVectors.vectorOf("发货与物流时效说明", 1024);

        double related = cosine(query, chunk);
        double unrelatedScore = cosine(query, unrelated);

        assertThat(related).isGreaterThan(0.7d);
        assertThat(unrelatedScore).isLessThan(0.7d);
        assertThat(related).isGreaterThan(unrelatedScore);
    }

    @Test
    @DisplayName("不同文本的向量不同（噪声不是常数）")
    void differentTextsDiffer() {
        assertThat(MockEmbeddingVectors.vectorOf("退货政策", 1024))
                .isNotEqualTo(MockEmbeddingVectors.vectorOf("退款政策", 1024));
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
