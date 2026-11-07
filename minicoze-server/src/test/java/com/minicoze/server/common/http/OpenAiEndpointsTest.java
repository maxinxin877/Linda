package com.minicoze.server.common.http;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * 端点拼接。
 *
 * <p>这组用例保护的是一次真实故障：探活模块把已含 /embeddings 的 baseUrl
 * 又拼了一次，请求打到 /embeddings/embeddings 回 404，
 * 而界面上只显示「上游不认识该模型标识」，看不出是 URL 拼错。
 */
@DisplayName("OpenAI 兼容端点拼接")
class OpenAiEndpointsTest {

    @Nested
    @DisplayName("embeddingsUri")
    class EmbeddingsUri {

        @Test
        @DisplayName("根路径 → 追加 /embeddings")
        void appendsToRootPath() {
            assertThat(OpenAiEndpoints.embeddingsUri("https://api.siliconflow.cn/v1"))
                    .isEqualTo("https://api.siliconflow.cn/v1/embeddings");
        }

        @Test
        @DisplayName("已是完整端点 → 不重复拼接（本次故障的回归用例）")
        void doesNotDoubleAppend() {
            // 这是事故发生时的真实配置值：base_url 直接填了完整端点。
            // 修复前这里会拼成 /embeddings/embeddings，上游回 404。
            assertThat(OpenAiEndpoints.embeddingsUri("https://api.siliconflow.cn/v1/embeddings"))
                    .isEqualTo("https://api.siliconflow.cn/v1/embeddings");
        }

        @Test
        @DisplayName("根路径带结尾斜杠 → 归一后再拼")
        void trimsTrailingSlashOnRoot() {
            assertThat(OpenAiEndpoints.embeddingsUri("https://api.siliconflow.cn/v1/"))
                    .isEqualTo("https://api.siliconflow.cn/v1/embeddings");
        }

        @Test
        @DisplayName("完整端点带结尾斜杠 → 归一后仍是同一端点")
        void trimsTrailingSlashOnFullEndpoint() {
            assertThat(OpenAiEndpoints.embeddingsUri("https://api.siliconflow.cn/v1/embeddings/"))
                    .isEqualTo("https://api.siliconflow.cn/v1/embeddings");
        }

        @Test
        @DisplayName("多个结尾斜杠 → 全部去掉")
        void trimsMultipleTrailingSlashes() {
            assertThat(OpenAiEndpoints.embeddingsUri("https://api.siliconflow.cn/v1///"))
                    .isEqualTo("https://api.siliconflow.cn/v1/embeddings");
        }

        @Test
        @DisplayName("首尾空白 → 忽略")
        void trimsWhitespace() {
            assertThat(OpenAiEndpoints.embeddingsUri("  https://api.siliconflow.cn/v1  "))
                    .isEqualTo("https://api.siliconflow.cn/v1/embeddings");
        }

        @Test
        @DisplayName("null / 空串 → 不抛异常，返回 /embeddings")
        void handlesNullAndBlank() {
            assertThat(OpenAiEndpoints.embeddingsUri(null)).isEqualTo("/embeddings");
            assertThat(OpenAiEndpoints.embeddingsUri("")).isEqualTo("/embeddings");
            assertThat(OpenAiEndpoints.embeddingsUri("   ")).isEqualTo("/embeddings");
        }

        @Test
        @DisplayName("对照：根路径结果里只有一个 /embeddings")
        void containsExactlyOneSuffix() {
            // 反向断言：确认没有拼成两段。用 containsOnlyOnce 而非 endsWith，
            // 因为 endsWith 对 /embeddings/embeddings 同样成立，抓不到重复。
            assertThat(OpenAiEndpoints.embeddingsUri("https://host/v1"))
                    .containsOnlyOnce("/embeddings");
        }
    }

    @Nested
    @DisplayName("chatCompletionsUri")
    class ChatCompletionsUri {

        @Test
        @DisplayName("根路径 → 追加 /chat/completions")
        void appendsToRootPath() {
            assertThat(OpenAiEndpoints.chatCompletionsUri("https://api.deepseek.com/v1"))
                    .isEqualTo("https://api.deepseek.com/v1/chat/completions");
        }

        @Test
        @DisplayName("已是完整端点 → 不重复拼接")
        void doesNotDoubleAppend() {
            assertThat(OpenAiEndpoints.chatCompletionsUri(
                            "https://api.deepseek.com/v1/chat/completions"))
                    .isEqualTo("https://api.deepseek.com/v1/chat/completions");
        }

        @Test
        @DisplayName("结尾斜杠 → 归一")
        void trimsTrailingSlash() {
            assertThat(OpenAiEndpoints.chatCompletionsUri("https://api.deepseek.com/v1/"))
                    .isEqualTo("https://api.deepseek.com/v1/chat/completions");
        }
    }

    @Nested
    @DisplayName("trimTrailingSlashes")
    class TrimTrailingSlashes {

        @Test
        @DisplayName("去掉全部结尾斜杠")
        void removesAll() {
            assertThat(OpenAiEndpoints.trimTrailingSlashes("http://localhost:8000///"))
                    .isEqualTo("http://localhost:8000");
        }

        @Test
        @DisplayName("没有结尾斜杠时原样返回")
        void keepsAsIs() {
            assertThat(OpenAiEndpoints.trimTrailingSlashes("http://localhost:8000"))
                    .isEqualTo("http://localhost:8000");
        }

        @Test
        @DisplayName("只去掉结尾，不动中间")
        void keepsInnerSlashes() {
            assertThat(OpenAiEndpoints.trimTrailingSlashes("https://host/v1/"))
                    .isEqualTo("https://host/v1");
        }
    }
}
